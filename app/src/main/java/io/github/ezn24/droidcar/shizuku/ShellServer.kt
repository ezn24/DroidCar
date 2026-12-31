package io.github.ezn24.droidcar.shizuku

import android.content.Context
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** What [IShellServer.exec] writes into its pipe: the output, then the exit code in the last 4 bytes. */
internal object ShellFrame {
    fun write(
        output: InputStream,
        to: OutputStream,
        exitCode: () -> Int,
    ) {
        runCatching { output.copyTo(to) }
        to.write(ByteBuffer.allocate(4).putInt(exitCode()).array())
    }

    /** null = the server died before it could finish the frame. */
    fun read(bytes: ByteArray): Pair<Int, String>? {
        if (bytes.size < 4) return null
        val end = bytes.size - 4
        return ByteBuffer.wrap(bytes, end, 4).int to String(bytes, 0, end).trim()
    }
}

/** How the two shell processes are started; both the ADB connection and a running server run these lines. */
internal object ShellCommands {
    const val SERVER_SUFFIX = ":shell_server"

    private fun quote(text: String) = "'" + text.replace("'", "'\\''") + "'"

    /**
     * Starts [mainClass] detached. Leaving adbd's cgroup is what lets it live on after wireless debugging is switched
     * off: init kills the whole group with adbd. Every path is tried, phones differ in which one exists.
     */
    private fun detached(
        apk: String,
        processName: String,
        mainClass: String,
        args: List<String>,
    ): String =
        "for f in /sys/fs/cgroup/cgroup.procs /acct/cgroup.procs /dev/cg2_bpf/cgroup.procs; do " +
            "[ -e \$f ] && echo \$\$ > \$f; done 2>/dev/null; " +
            "CLASSPATH=${quote(apk)} setsid nohup app_process /system/bin --nice-name=${quote(processName)} $mainClass " +
            args.joinToString(" ") { quote(it) } + " </dev/null >/dev/null 2>/data/local/tmp/droidcar_shell.log &"

    fun server(
        apk: String,
        packageName: String,
        uid: Int,
        version: Int,
    ): String =
        detached(
            apk,
            packageName + SERVER_SUFFIX,
            ShellServerMain::class.java.name,
            listOf(packageName, uid.toString(), version.toString()),
        )

    /** A server nobody holds any more (the app's data was cleared) must not stay next to the new one. */
    fun killServers(packageName: String): String = "pkill -f '^${packageName.replace(".", "\\.")}$SERVER_SUFFIX\$'"

    fun carInput(
        apk: String,
        packageName: String,
    ): String = detached(apk, "$packageName:car_input", CarInputMain::class.java.name, listOf(packageName))
}

/** Shared by the two app_process entry points. Runs as uid 2000, where hidden API is not blocked. */
internal object ShellProcess {
    /** A context of our own package, the way Shizuku gives one to a user service. */
    fun context(packageName: String): Context {
        val threadClass = Class.forName("android.app.ActivityThread")
        val thread = threadClass.getMethod("systemMain").invoke(null)
        val system = threadClass.getMethod("getSystemContext").invoke(thread) as Context
        val own = system.createPackageContext(packageName, Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY)
        // Services that ask for ActivityThread.currentApplication() need one; without it the plain context has to do
        return runCatching {
            val apk =
                own.javaClass
                    .getDeclaredField("mPackageInfo")
                    .apply { isAccessible = true }
                    .get(own)
            val make =
                apk.javaClass.declaredMethods.first {
                    it.name in setOf("makeApplicationInner", "makeApplication") &&
                        it.parameterTypes.size == 2 &&
                        it.parameterTypes[0] == Boolean::class.javaPrimitiveType
                }
            make.isAccessible = true
            val app = make.invoke(apk, true, null) as Context
            threadClass.getDeclaredField("mInitialApplication").apply { isAccessible = true }.set(thread, app)
            app
        }.getOrDefault(own)
    }

    /** Hands [extras] to the app's [OwnShellProvider]; starts the app when it is not running. */
    fun deliver(
        packageName: String,
        method: String,
        extras: Bundle,
    ) {
        val services = Class.forName("android.os.ServiceManager")
        val binder = services.getMethod("getService", String::class.java).invoke(null, "activity")
        val am =
            Class
                .forName("android.app.IActivityManager\$Stub")
                .getMethod("asInterface", IBinder::class.java)
                .invoke(null, binder)!!
        val authority = packageName + OwnShellProvider.AUTHORITY_SUFFIX
        val token = Binder()
        val holder =
            am.javaClass
                .getMethod(
                    "getContentProviderExternal",
                    String::class.java,
                    Int::class.javaPrimitiveType,
                    IBinder::class.java,
                    String::class.java,
                ).invoke(am, authority, 0, token, "droidcar")
                ?: error("the app's provider did not answer")
        val provider = holder.javaClass.getField("provider").get(holder) ?: error("the app's provider is gone")
        val from =
            android.content.AttributionSource
                .Builder(android.os.Process.myUid())
                .setPackageName("com.android.shell")
                .build()
        try {
            provider.javaClass
                .getMethod(
                    "call",
                    android.content.AttributionSource::class.java,
                    String::class.java,
                    String::class.java,
                    String::class.java,
                    Bundle::class.java,
                ).invoke(provider, from, authority, method, null, extras)
        } finally {
            runCatching {
                am.javaClass
                    .getMethod("removeContentProviderExternal", String::class.java, IBinder::class.java)
                    .invoke(am, authority, token)
            }
        }
    }

    fun log(message: String) = System.err.println("${System.currentTimeMillis()} $message")
}

/**
 * The process DroidCar starts itself over wireless debugging (the choice next to Shizuku, owner's request 2026-12-31).
 * It runs commands and keeps the :car_input binder; everything else stays in the services both ways share.
 *
 * It answers only the app's uid. The app finds it again after its own restart by touching a loopback port: that carries
 * no request, it only makes the server send its binder to the app's provider once more, so another app gains nothing.
 */
object ShellServerMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val packageName = args[0]
        val appUid = args[1].toInt()
        val version = args[2].toInt()
        @Suppress("DEPRECATION")
        Looper.prepareMainLooper()
        try {
            val context = ShellProcess.context(packageName)
            val door = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
            val server = Server(appUid, version)
            val announce = {
                ShellProcess.deliver(
                    packageName,
                    OwnShellProvider.METHOD_SERVER,
                    Bundle().apply {
                        putBinder(OwnShellProvider.KEY_BINDER, server)
                        putInt(OwnShellProvider.KEY_PORT, door.localPort)
                    },
                )
            }
            announce()
            ShellProcess.log("server up pid=${android.os.Process.myPid()} version=$version")
            Thread({
                while (true) {
                    runCatching { door.accept().close() }.onFailure { return@Thread }
                    runCatching(announce).onFailure { ShellProcess.log("binder not delivered: $it") }
                    Thread.sleep(500)
                }
            }, "door").start()
            Thread({
                while (true) {
                    Thread.sleep(PACKAGE_CHECK_MS)
                    // Uninstalled: nobody else would ever stop this process
                    val gone =
                        runCatching { context.packageManager.getPackageInfo(packageName, 0) }
                            .exceptionOrNull() is android.content.pm.PackageManager.NameNotFoundException
                    if (gone) exitProcess(0)
                }
            }, "package-check").start()
            Looper.loop()
        } catch (error: Throwable) {
            ShellProcess.log("server failed: ${error.stackTraceToString()}")
            exitProcess(1)
        }
    }

    private const val PACKAGE_CHECK_MS = 10 * 60_000L

    private class Server(
        private val appUid: Int,
        private val version: Int,
    ) : IShellServer.Stub() {
        private val kept = ConcurrentHashMap<String, IBinder>()
        private val timeouts = Executors.newSingleThreadScheduledExecutor { Thread(it, "exec-timeout").apply { isDaemon = true } }

        private fun guard() {
            if (getCallingUid() != appUid) throw SecurityException("not the app")
        }

        override fun version(): Int {
            guard()
            return version
        }

        override fun pid(): Int {
            guard()
            return android.os.Process.myPid()
        }

        override fun exec(
            cmd: String,
            timeoutMs: Long,
        ): ParcelFileDescriptor {
            guard()
            val (reader, writer) = ParcelFileDescriptor.createPipe()
            val process =
                try {
                    ProcessBuilder("sh", "-c", cmd)
                        .apply { environment().remove("CLASSPATH") }
                        .redirectError(java.io.File("/dev/null"))
                        .start()
                } catch (error: Throwable) {
                    reader.close()
                    writer.close()
                    throw IllegalStateException("exec failed: ${error.message}")
                }
            val watchdog = timeouts.schedule({ process.destroyForcibly() }, timeoutMs, TimeUnit.MILLISECONDS)
            Thread({
                runCatching {
                    ParcelFileDescriptor.AutoCloseOutputStream(writer).use { out ->
                        ShellFrame.write(process.inputStream, out) { process.waitFor() }
                    }
                }
                watchdog.cancel(false)
                process.destroy()
            }, "exec").start()
            return reader
        }

        override fun keep(
            key: String,
            binder: IBinder,
        ) {
            guard()
            kept[key] = binder
            runCatching { binder.linkToDeath({ kept.remove(key, binder) }, 0) }.onFailure { kept.remove(key, binder) }
        }

        override fun kept(key: String): IBinder? {
            guard()
            return kept[key]?.takeIf { it.pingBinder() }
        }

        override fun exit() {
            guard()
            Thread {
                Thread.sleep(200)
                exitProcess(0)
            }.start()
        }
    }
}

/** Entry point of the :car_input process when Shizuku does not start it (same class, same process name). */
object CarInputMain {
    @JvmStatic
    fun main(args: Array<String>) {
        @Suppress("DEPRECATION")
        Looper.prepareMainLooper()
        try {
            val service = CarInputServiceImpl(ShellProcess.context(args[0]))
            ShellProcess.deliver(
                args[0],
                OwnShellProvider.METHOD_CAR_INPUT,
                Bundle().apply { putBinder(OwnShellProvider.KEY_BINDER, service) },
            )
            Looper.loop()
        } catch (error: Throwable) {
            ShellProcess.log("car_input failed: ${error.stackTraceToString()}")
            exitProcess(1)
        }
    }
}
