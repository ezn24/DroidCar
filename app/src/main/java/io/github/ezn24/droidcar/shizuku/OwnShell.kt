package io.github.ezn24.droidcar.shizuku

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.Settings
import io.github.ezn24.droidcar.SessionController
import io.github.ezn24.droidcar.ui.ScreenDimmer
import io.github.ezn24.droidcar.util.Bg
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/** Who gives DroidCar its shell access: the Shizuku app (default), or DroidCar's own process over wireless debugging. */
enum class ShellMode {
    SHIZUKU,
    WIRELESS,
    ;

    companion object {
        private const val PREFS = "shell_mode"
        private const val KEY = "mode"

        @Volatile private var cached: ShellMode? = null

        fun of(context: Context): ShellMode =
            cached ?: (
                if (prefs(context).getString(KEY, null) == WIRELESS.name) WIRELESS else SHIZUKU
            ).also { cached = it }

        fun set(
            context: Context,
            mode: ShellMode,
        ) {
            if (of(context) == mode) return
            prefs(context).edit().putString(KEY, mode.name).apply()
            cached = mode
            OwnShell.onModeChanged(context.applicationContext, mode)
        }

        private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }
}

/**
 * The app's side of [ShellServerMain]: finds a running server, starts one over wireless debugging, and runs commands in it.
 *
 * A server lives until the phone restarts. Starting one needs Wi-Fi (Android offers wireless debugging only there), so
 * after a restart it is started by a job as soon as the phone is on Wi-Fi, not when the car is already waiting.
 */
object OwnShell {
    enum class Status { NOT_PAIRED, STOPPED, STARTING, RUNNING }

    /** Why the last start or pairing failed, for the dialog. */
    enum class Problem { NONE, NO_WIFI, NOT_FOUND, NOT_PAIRED, WRONG_CODE, NO_ANSWER }

    private const val PREFS = "own_shell"
    private const val KEY_PAIRED = "paired"
    private const val KEY_PORT = "port"
    private const val KEY_KEEP_WIRELESS = "keep_wireless"
    private const val JOB_ID = 7301

    @Volatile private var server: IShellServer? = null

    @Volatile var problem = Problem.NONE
        private set

    private val starting = AtomicBoolean()
    private val upgrading = AtomicBoolean()
    private val arrival = Object()

    private fun log(message: String) = SessionController.appendLog("SHELL: $message")

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    val running: Boolean get() = server?.asBinder()?.isBinderAlive == true

    fun paired(context: Context) = prefs(context).getBoolean(KEY_PAIRED, false)

    fun status(context: Context): Status =
        when {
            running -> Status.RUNNING
            starting.get() -> Status.STARTING
            paired(context) -> Status.STOPPED
            else -> Status.NOT_PAIRED
        }

    /** Names the way and what is missing: "not running" alone did not say that the pairing was gone (owner, 2026-12-31). */
    fun statusText(context: Context): Int =
        when (status(context)) {
            Status.NOT_PAIRED -> io.github.ezn24.droidcar.R.string.own_shell_hint_new
            Status.STARTING -> io.github.ezn24.droidcar.R.string.own_shell_hint_starting
            else -> io.github.ezn24.droidcar.R.string.own_shell_hint_stopped
        }

    // ---- Binders from the shell side (OwnShellProvider) ----

    fun onServer(
        app: Context,
        binder: IBinder,
        port: Int,
    ) {
        val fresh = IShellServer.Stub.asInterface(binder)
        if (ShellMode.of(app) != ShellMode.WIRELESS) {
            // Left over from before the user went back to Shizuku
            Bg.run("own-shell-stop") { runCatching { fresh.exit() } }
            return
        }
        val old = server
        runCatching {
            binder.linkToDeath({
                if (server?.asBinder() === binder) {
                    server = null
                    log("the shell process ended")
                    CarInputClient.onOwnServerGone()
                    // Now, not by the job: the scheduler took more than 25 s on the S24, too long in a car
                    autoStart(app)
                }
            }, 0)
        }.onFailure { return }
        server = fresh
        prefs(app).edit().putInt(KEY_PORT, port).apply()
        synchronized(arrival) { arrival.notifyAll() }
        if (old != null && old.asBinder() !== binder) runCatching { old.exit() }
        // Not on the binder thread: the shell process waits for this call to return
        Bg.run("own-shell-ready") {
            val wanted = CarInputClient.appVersion(app)
            val version = runCatching { fresh.version() }.getOrDefault(-1)
            if (version != wanted && upgrading.compareAndSet(false, true)) {
                log("shell process of app version $version found, replacing it (no Wi-Fi needed)")
                exec(ShellCommands.server(app.applicationInfo.sourceDir, app.packageName, app.applicationInfo.uid, wanted), 5_000L)
                return@run
            }
            log("shell process ready pid=${runCatching { fresh.pid() }.getOrDefault(-1)}")
            grantSettings(app)
            CarInputClient.onOwnServerReady(app)
            ScreenDimmer.syncScreenTimeout(app)
        }
    }

    fun onCarInput(
        app: Context,
        binder: IBinder,
    ) {
        if (ShellMode.of(app) != ShellMode.WIRELESS) return
        Bg.run("own-shell-input") {
            runCatching { server?.keep(inputKey(app), binder) }
            CarInputClient.onOwnService(binder)
        }
    }

    private fun inputKey(app: Context) = "car_input:${CarInputClient.appVersion(app)}"

    /** The running :car_input process of this app version, or a new one. Its binder arrives in [CarInputClient.onOwnService]. */
    internal fun bindCarInput(app: Context) {
        val kept = runCatching { server?.kept(inputKey(app)) }.getOrNull()
        if (kept != null) return CarInputClient.onOwnService(kept)
        exec(ShellCommands.carInput(app.applicationInfo.sourceDir, app.packageName), 5_000L)
    }

    // ---- Commands ----

    fun exec(
        cmd: String,
        timeoutMs: Long,
    ): Shell.Result {
        val target = server ?: return Shell.Result(-1, "shell process not connected")
        return try {
            val bytes = ParcelFileDescriptor.AutoCloseInputStream(target.exec(cmd, timeoutMs)).use { it.readBytes() }
            val (code, output) = ShellFrame.read(bytes) ?: return Shell.Result(-1, "the shell process ended")
            Shell.Result(code, output)
        } catch (error: Exception) {
            Shell.Result(-1, "command execution failed: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    // ---- Start ----

    private fun awaitServer(timeoutMs: Long): Boolean {
        val until = SystemClock.uptimeMillis() + timeoutMs
        synchronized(arrival) {
            while (!running) {
                val left = until - SystemClock.uptimeMillis()
                if (left <= 0) return false
                arrival.wait(left)
            }
        }
        return true
    }

    /** A server that outlived the app's process sends its binder again when its port is touched. */
    private fun findRunning(app: Context): Boolean {
        if (running) return true
        val port = prefs(app).getInt(KEY_PORT, 0)
        if (port == 0) return false
        val open = runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 500) } }.isSuccess
        return open && awaitServer(3_000L)
    }

    /** Pairs with the code from the phone's settings, then starts the server. Background thread. */
    fun pair(
        context: Context,
        host: String,
        port: Int,
        code: String,
    ): Boolean {
        val app = context.applicationContext
        try {
            WirelessAdb(app).pair(host, port, code)
        } catch (error: Throwable) {
            problem = Problem.WRONG_CODE
            log("pairing failed: ${error.javaClass.simpleName} ${error.message}")
            return false
        }
        prefs(app).edit().putBoolean(KEY_PAIRED, true).apply()
        log("paired with this phone's wireless debugging")
        return start(app)
    }

    /** Finds or starts the server. Background thread; false = [problem] says why. */
    fun start(context: Context): Boolean {
        val app = context.applicationContext
        if (findRunning(app)) return true
        if (!paired(app)) {
            problem = Problem.NOT_PAIRED
            return false
        }
        if (!starting.compareAndSet(false, true)) return awaitServer(START_MS)
        try {
            problem = Problem.NONE
            if (!onWifi(app)) {
                problem = Problem.NO_WIFI
                log("not started: wireless debugging needs Wi-Fi")
                return false
            }
            val switchedOn = switchWireless(app, true)
            if (!launch(app)) return false
            if (switchedOn) switchOffAgain(app)
            return true
        } finally {
            starting.set(false)
        }
    }

    private fun launch(app: Context): Boolean {
        val info = app.applicationInfo
        val command =
            ShellCommands.killServers(app.packageName) + "; " +
                ShellCommands.server(info.sourceDir, app.packageName, info.uid, CarInputClient.appVersion(app)) +
                " sleep 1"
        try {
            try {
                WirelessAdb(app).run(command)
            } catch (_: WirelessAdb.NotPaired) {
                // The library takes every TLS protocol error for a missing pairing: ask twice before believing it
                Thread.sleep(1_000)
                WirelessAdb(app).run(command)
            }
        } catch (error: Throwable) {
            problem =
                when (error) {
                    is WirelessAdb.NotPaired -> Problem.NOT_PAIRED
                    is WirelessAdb.NotFound -> Problem.NOT_FOUND
                    else -> Problem.NO_ANSWER
                }
            if (error is WirelessAdb.NotPaired) prefs(app).edit().putBoolean(KEY_PAIRED, false).apply()
            log("not started: ${error.javaClass.simpleName} ${error.message}")
            return false
        }
        if (awaitServer(START_MS)) return true
        problem = Problem.NO_ANSWER
        val said = runCatching { WirelessAdb(app).run("tail -c 1500 /data/local/tmp/droidcar_shell.log") }.getOrNull()
        log("the shell process did not answer: ${said?.takeIf { it.isNotBlank() } ?: "it left no message"}")
        return false
    }

    private fun onWifi(app: Context): Boolean {
        val connectivity = app.getSystemService(android.net.ConnectivityManager::class.java) ?: return false
        @Suppress("DEPRECATION")
        return connectivity.allNetworks.any {
            connectivity.getNetworkCapabilities(it)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
        }
    }

    // ---- The phone's wireless debugging switch ----

    private fun maySwitch(app: Context) =
        app.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** With this grant the next start (after a phone restart) needs no visit to the developer options. */
    private fun grantSettings(app: Context) {
        if (maySwitch(app)) return
        val result = exec("pm grant ${app.packageName} android.permission.WRITE_SECURE_SETTINGS", 5_000L)
        log("may switch wireless debugging itself from now on: ${result.ok}")
    }

    /** Returns whether it was off and is on now. */
    private fun switchWireless(
        app: Context,
        on: Boolean,
    ): Boolean {
        if (!maySwitch(app)) return false
        val resolver = app.contentResolver
        val current = Settings.Global.getInt(resolver, "adb_wifi_enabled", 0) == 1
        if (current == on) return false
        return runCatching {
            Settings.Global.putInt(resolver, "adb_wifi_enabled", if (on) 1 else 0)
            log("wireless debugging switched ${if (on) "on" else "off"}")
            true
        }.getOrDefault(false)
    }

    /**
     * What DroidCar switched on it switches off again: the open door is needed only for the start. On a phone that ends
     * our process with it, that is remembered and wireless debugging stays on from then on.
     */
    private fun switchOffAgain(app: Context) {
        if (prefs(app).getBoolean(KEY_KEEP_WIRELESS, false) || !usbDebugging(app)) return
        if (!switchWireless(app, false)) return
        Thread.sleep(SURVIVE_MS)
        if (running) return
        log("the shell process does not outlive wireless debugging on this phone, leaving it on")
        prefs(app).edit().putBoolean(KEY_KEEP_WIRELESS, true).apply()
        switchWireless(app, true)
        launch(app)
    }

    /**
     * adbd runs while USB or wireless debugging is on, and the phone switches the wireless one off when it leaves the
     * Wi-Fi. On the S24 (Android 17, 2026-12-31) the shell may not leave adbd's cgroup, so with both off our process ends.
     */
    fun usbDebugging(context: Context): Boolean = Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1

    // ---- Without the user ----

    /** Process start, phone restart, a lost server: take the running one, else start one, else wait for Wi-Fi. */
    fun autoStart(context: Context) {
        val app = context.applicationContext
        if (ShellMode.of(app) != ShellMode.WIRELESS || !paired(app)) return
        Bg.run("own-shell-start") { if (!start(app)) schedule(app) }
    }

    private fun schedule(app: Context) {
        if (!paired(app)) return
        // Any Wi-Fi: "unmetered" never came true on another phone's hotspot (S24, 2026-12-31)
        val wifi =
            android.net.NetworkRequest
                .Builder()
                .addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                .build()
        val job =
            JobInfo
                .Builder(JOB_ID, ComponentName(app, OwnShellJob::class.java))
                .setRequiredNetwork(wifi)
                .setMinimumLatency(5_000L)
                .setBackoffCriteria(60_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build()
        runCatching { app.getSystemService(JobScheduler::class.java).schedule(job) }
    }

    internal fun onModeChanged(
        app: Context,
        mode: ShellMode,
    ) {
        val wireless = mode == ShellMode.WIRELESS
        log("shell access by $mode")
        app.packageManager.setComponentEnabledSetting(
            ComponentName(app, OwnShellBootReceiver::class.java),
            if (wireless) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
            PackageManager.DONT_KILL_APP,
        )
        if (!wireless) {
            app.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
            val old = server
            server = null
            Bg.run("own-shell-stop") { runCatching { old?.exit() } }
        }
        CarInputClient.onModeChanged(app)
        if (wireless) autoStart(app)
    }

    private const val START_MS = 15_000L
    private const val SURVIVE_MS = 4_000L
}

/** Starts the server once the phone is on Wi-Fi. */
class OwnShellJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        if (ShellMode.of(app) != ShellMode.WIRELESS) return false
        Bg.run("own-shell-job") { jobFinished(params, !OwnShell.start(app) && OwnShell.paired(app)) }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true
}

/** Enabled only while wireless debugging is the choice; the process start it causes is what matters (SenderApp). */
class OwnShellBootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) OwnShell.autoStart(context)
    }
}
