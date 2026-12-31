package io.github.ezn24.droidcar.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.ui.UiStrings
import io.github.ezn24.droidcar.util.Bg
import moe.shizuku.server.IShizukuService
import java.io.FileInputStream
import java.util.concurrent.TimeUnit

/**
 * Shizuku gateway + shell execution + CarInput UserService binding.
 * Activation (wireless debugging, Android 11+, no root): Developer options -> Wireless debugging -> pair -> tap Start in the Shizuku app.
 * (Ported from the reference project android-auto)
 */
object ShizukuGate {
    enum class State { NOT_INSTALLED, NOT_RUNNING, UNAUTHORIZED, READY }

    /** Shizuku permission request code (the grant callback filters on it). */
    const val PERMISSION_REQUEST_CODE = 101

    /** Shizuku app package name (shared by launch/detection). */
    const val PACKAGE_NAME = "moe.shizuku.privileged.api"

    /**
     * The service is checked before the app: Sui (root + Zygisk, issue #2) serves the same Shizuku API with no Shizuku
     * app installed, so "app missing" only means not installed when no service answers either.
     */
    fun state(context: Context): State {
        // Our own process over wireless debugging: it runs or it does not, there is nothing to install or to allow
        if (ShellMode.of(context) == ShellMode.WIRELESS) return if (OwnShell.running) State.READY else State.NOT_RUNNING
        try {
            if (rikka.shizuku.Shizuku.pingBinder()) {
                return if (rikka.shizuku.Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                    State.READY
                } else {
                    State.UNAUTHORIZED
                }
            }
        } catch (_: Throwable) {
        }
        return try {
            context.packageManager.getPackageInfo(PACKAGE_NAME, 0)
            State.NOT_RUNNING
        } catch (_: PackageManager.NameNotFoundException) {
            State.NOT_INSTALLED
        }
    }

    internal fun localizedGuidanceOf(state: State): ShizukuGuidance {
        val context = io.github.ezn24.droidcar.SessionController.appContext
        if (state != State.READY && context != null && ShellMode.of(context) == ShellMode.WIRELESS) {
            return ShizukuGuidance(UiStrings.text(OwnShell.statusText(context)), UiStrings.text(R.string.own_shell_body), null)
        }
        return shizukuGuidanceOf(state)
    }

    private fun shizukuGuidanceOf(state: State): ShizukuGuidance =
        when (state) {
            State.NOT_INSTALLED ->
                ShizukuGuidance(
                    UiStrings.text(R.string.shizuku_install),
                    UiStrings.text(R.string.shizuku_install_body),
                    null,
                )
            State.NOT_RUNNING ->
                ShizukuGuidance(
                    UiStrings.text(R.string.shizuku_start),
                    UiStrings.text(R.string.shizuku_start_body),
                    UiStrings.text(R.string.shizuku_open),
                )
            State.UNAUTHORIZED ->
                ShizukuGuidance(
                    UiStrings.text(R.string.shizuku_allow),
                    UiStrings.text(R.string.shizuku_allow_body),
                    UiStrings.text(R.string.shizuku_request),
                )
            State.READY -> ShizukuGuidance(UiStrings.text(R.string.shizuku_ready), "", null)
        }

    fun requestPermission() {
        try {
            rikka.shizuku.Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
        } catch (error: Throwable) {
            Log.w("ShizukuGate", "permission request failed", error)
        }
    }
}

/** Guidance content when Shizuku is not ready (see [ShizukuGate.localizedGuidanceOf]). */
internal data class ShizukuGuidance(
    val title: String,
    val message: String,
    /** null = no primary action available on this device (nowhere to jump when not installed). */
    val primaryLabel: String?,
)

/** Runs commands as the shell user (same as adb shell). Shizuku api 13 must call newProcess through the IShizukuService binder. */
object Shell {
    class Result(
        val exitCode: Int,
        val output: String,
    ) {
        val ok: Boolean get() = exitCode == 0
    }

    /** Cumulative count of `Shell.exec` calls made on the main thread (diagnostic; see the guard in [exec]). */
    @Volatile
    var mainThreadViolations: Int = 0
        private set

    /**
     * Warning sink for shell calls on the main thread (SessionController.appendLog).
     * One shell command is typically ~100ms and can time out after seconds; a few in a row is enough for an ANR.
     * This only shows up on real devices (logcat is unreadable under HKS), so it must go to the file log.
     */
    @Volatile
    var violationSink: ((String) -> Unit)? = null

    /** Kills commands that outlive their timeout (see [exec]). */
    private val timeoutWatchdog =
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "shell-timeout").apply { isDaemon = true }
        }

    fun exec(
        cmd: String,
        timeoutMs: Long = 6000L,
    ): Result {
        // **No shell on the UI thread**: every exec is a Shizuku newProcess + process wait.
        // We do not hard-block it here (that would break features that currently work), but we log a warning:
        // two real-device ANRs in the past came from this (detach cleanup, the landscape checkbox).
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            mainThreadViolations++
            violationSink?.invoke(
                "SHELL: WARNING shell called on main thread (#$mainThreadViolations) cmd=${cmd.take(60)}" +
                    " (${timeoutMs}ms limit) - use Bg.run / a background thread",
            )
        }
        val context = io.github.ezn24.droidcar.SessionController.appContext
        if (context != null && ShellMode.of(context) == ShellMode.WIRELESS) return OwnShell.exec(cmd, timeoutMs)
        val binder =
            rikka.shizuku.Shizuku.getBinder()
                ?: return Result(-1, "Shizuku not connected")
        return try {
            val service = IShizukuService.Stub.asInterface(binder)
            val process = service.newProcess(arrayOf("sh", "-c", cmd), null, null)

            Bg.run("shell-stderr") {
                try {
                    process.errorStream.use { pfd ->
                        FileInputStream(pfd.fileDescriptor).readBytes()
                    }
                } catch (_: Exception) {
                }
            }

            // The timeout must cover the read too: readBytes() waits for EOF, so a hung command used to block the caller
            // forever before waitForTimeout was even reached. Destroying the process closes its stdout and ends the read.
            val watchdog =
                timeoutWatchdog.schedule({ runCatching { process.destroy() } }, timeoutMs, TimeUnit.MILLISECONDS)
            val output =
                try {
                    process.inputStream.use { pfd ->
                        FileInputStream(pfd.fileDescriptor).readBytes().decodeToString().trim()
                    }
                } catch (_: Exception) {
                    ""
                }

            if (!process.waitForTimeout(timeoutMs, TimeUnit.MILLISECONDS.toString())) {
                process.destroy()
            }
            watchdog.cancel(false)
            val exit =
                try {
                    process.exitValue()
                } catch (_: Exception) {
                    -1
                }
            Result(exit, output)
        } catch (e: Exception) {
            Result(-1, "command execution failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}

/**
 * CarInput UserService binding management: bind once, then all touch injection goes straight to the resident shell
 * process (millisecond level).
 */
object CarInputClient {
    @Volatile
    var service: ICarInput? = null
        private set

    /**
     * Waits for the UserService to be ready (blocking, **call only from a background thread**).
     *
     * Right after the session activates the service may still be spawning. Judging "trusted display unavailable" at that
     * point and falling back to an app-side PUBLIC display needlessly gives up the trusted display's IME/touch advantages,
     * and the fallback relies on the UserService even more (2026-10-22 K60E: first touch injection failed, log
     * showed "three displays created (fallback)").
     *
     * @return the ready service; null on timeout (the caller applies its existing fallback logic).
     */
    fun awaitReady(
        context: Context,
        timeoutMs: Long = 3_000L,
    ): ICarInput? {
        service?.let { return it }
        ensure(context)
        val deadline = android.os.SystemClock.uptimeMillis() + timeoutMs
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            service?.let { return it }
            try {
                Thread.sleep(50)
            } catch (_: InterruptedException) {
                return service
            }
            ensure(context)
        }
        return service
    }

    @Volatile private var checkedPid = -1
    private val restartedForDisplays =
        java.util.concurrent.atomic
            .AtomicBoolean()

    /**
     * Once per service process, before a car needs it: can the service create a virtual display at all? On a Pixel 9 Pro XL
     * (issue #9) one process failed every privileged call for as long as it lived (displays, touch, Bluetooth scan mode),
     * so two sessions got displays that show the phone's lock screen and take no touch. Such a process is replaced once;
     * never while it holds displays (a parked map). Background thread.
     */
    fun checkDisplays(context: Context) {
        val svc = awaitReady(context, 10_000L) ?: return
        if (checkProcess(svc) || !restartedForDisplays.compareAndSet(false, true)) return
        val held = runCatching { svc.heldDisplays().size }.getOrDefault(0)
        if (held > 0) {
            diag("service cannot create displays but still holds $held - not restarted", force = true)
            return
        }
        val pid = runCatching { svc.pid() }.getOrDefault(-1)
        if (pid <= 0) return
        diag("service pid=$pid cannot create displays - restarting it", force = true)
        Shell.exec("kill -9 $pid", 3_000L)
        Thread.sleep(500) // let the death callback pass before binding again
        if (service === svc) service = null
        binding = false
        bindingSince = 0L
        lastBindAttemptAt = 0L
        val fresh = awaitReady(context, 10_000L)
        diag("restarted service can create displays=${fresh != null && checkProcess(fresh)}", force = true)
    }

    private fun checkProcess(svc: ICarInput): Boolean {
        val pid = runCatching { svc.pid() }.getOrDefault(-1)
        if (pid > 0 && pid == checkedPid) return true
        val reader = android.media.ImageReader.newInstance(64, 64, android.graphics.PixelFormat.RGBA_8888, 2)
        try {
            val id = runCatching { svc.createDisplay("CarPlayProbe", 64, 64, 160, reader.surface, true) }.getOrDefault(-1)
            if (id < 0) {
                runCatching { svc.recentLog() }.getOrNull()?.lines()?.forEach { logSink?.invoke("SERVICE: $it") }
                return false
            }
            runCatching { svc.releaseDisplay(id) }
            checkedPid = pid
            return true
        } finally {
            reader.close()
        }
    }

    @Volatile
    private var binding = false

    @Volatile
    private var appContext: Context? = null

    /** UserService arguments (unbind needs the same instance). */
    @Volatile
    private var userServiceArgs: rikka.shizuku.Shizuku.UserServiceArgs? = null

    /** Diagnostic log sink (wired to the file log, since logcat is unreadable under HKS). */
    @Volatile
    var logSink: ((String) -> Unit)? = null

    private var diagAt = 0L

    private fun diag(
        message: String,
        force: Boolean = false,
    ) {
        Log.i(TAG, message)
        val now = android.os.SystemClock.uptimeMillis()
        if (!force && now - diagAt < 1_000L) return
        diagAt = now
        logSink?.invoke("SHIZUKU: $message")
    }

    private var binderListenerAdded = false

    /**
     * Reaps leftover UserService processes of old versions; returns the number actually killed (0 if the preconditions are not met).
     *
     * Shizuku reuses the resident shell process by "component + process name + version (lastUpdateTime)". After an APK
     * reinstall the old-version process is unaffected by force-stop and Shizuku does not reap it, while a virtual display can
     * only be released by the process that created it (releaseDisplay checks only its own map). The symptom is
     * "leftover displays detected after restart, cleanup releases 0/N". Here we enumerate :car_input processes and kill all
     * but the currently bound one: old processes hold only leftover displays, so reaping a process releases its displays
     * (touch injection is not interrupted, the current session's displays belong to the bound process).
     * Together with the UserService-side stale self-reap (CarInputServiceImpl) this is double insurance.
     *
     * Blocking (shell ps/kill), run it on a background thread; triggered once automatically after a successful bind.
     */
    fun reapStaleUserServices(): Int {
        val bound = service ?: return 0
        val keepPid =
            try {
                bound.pid()
            } catch (t: Throwable) {
                // Old dex has no pid() transaction (should not happen: Shizuku reuses by version, so the bound one is the current version)
                diag("reap skipped: pid() unavailable (${t.javaClass.simpleName})")
                return 0
            }
        val procName = (appContext?.packageName ?: return 0) + ":car_input"
        val ps = Shell.exec("ps -A -o PID,ARGS", 5_000L)
        if (!ps.ok) {
            diag("reap skipped: ps failed (${ps.output.take(40)})")
            return 0
        }
        val stale =
            ps.output
                .lineSequence()
                .mapNotNull { line ->
                    val parts = line.trim().split(Regex("\\s+"), limit = 2)
                    val pid = parts.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
                    if (parts.getOrNull(1) == procName && pid != keepPid) pid else null
                }.toList()
        if (stale.isEmpty()) return 0
        val killed = stale.count { pid -> Shell.exec("kill -9 $pid", 3_000L).ok }
        // force: the 1s throttle window right after bind would swallow this key result (always check it when troubleshooting)
        diag(
            "reaped $killed/${stale.size} old-version UserService processes " +
                "(their leftover virtual displays are released with them)",
            force = true,
        )
        return killed
    }

    /**
     * The service never answered a bind for [STUCK_PROCESS_TIMEOUTS] tries (issue #4, Galaxy S9310 Android 16, 2026-12-19:
     * Shizuku itself ready, 14 binds over 2 min without a callback, so no trusted displays, no touch and no sound; the same
     * phone did it on 2026-12-14). Rebinding only reaches a `:car_input` process that is already running, so one that hangs
     * (or an old one Shizuku keeps for this version) stays in the way forever, and [reapStaleUserServices] runs only after
     * a successful bind. Lists the processes once per app process and kills them; Shizuku starts a fresh one on the next
     * bind. Any displays such a process holds (a parked map) are lost with it, but nothing can use them while it does not
     * answer. Whether a hung process is what blocks that phone is inferred; the `ps` line says what was there.
     */
    @Volatile private var stuckKillDone = false

    private fun killUnansweringService() {
        if (stuckKillDone || service != null) return
        stuckKillDone = true
        val procName = (appContext?.packageName ?: return) + ":car_input"
        val ps = Shell.exec("ps -A -o PID,ETIME,ARGS", 5_000L)
        if (!ps.ok) {
            diag("service never answered; ps failed (${ps.output.take(60)})", force = true)
            return
        }
        val found =
            ps.output
                .lineSequence()
                .map { it.trim().split(Regex("\\s+"), limit = 3) }
                .filter { it.size == 3 && it[2] == procName }
                .toList()
        if (found.isEmpty()) {
            diag("service never answered and no $procName process is running (Shizuku did not start it)", force = true)
            return
        }
        val killed = found.count { Shell.exec("kill -9 ${it[0]}", 3_000L).ok }
        diag(
            "service never answered: killed $killed/${found.size} $procName process(es) " +
                found.joinToString { "pid=${it[0]} up=${it[1]}" } + "; the next bind starts a new one",
            force = true,
        )
    }

    /**
     * Powers the physical main display off/on (true screen-off, like scrcpy `-S`). Returns false on failure:
     * the ROM did not give the shell the needed permission, or no display token is obtainable on SDK 34+.
     */
    fun setPhysicalScreenPower(on: Boolean): Boolean =
        try {
            service?.setPhysicalScreenPower(on) ?: false
        } catch (t: Throwable) {
            diag("setPhysicalScreenPower($on) failed: ${t.javaClass.simpleName} ${t.message}")
            false
        }

    /**
     * Injects a key into the given display (iDrive knob -> D-pad/confirm key).
     * Goes through the UserService's injectInputEvent (millisecond level); on failure the caller falls back to shell `input -d`.
     */
    fun keyEvent(
        displayId: Int,
        keyCode: Int,
    ): Boolean =
        try {
            service?.keyEvent(displayId, keyCode) ?: false
        } catch (t: Throwable) {
            diag("keyEvent($displayId,$keyCode) failed: ${t.javaClass.simpleName} ${t.message}")
            false
        }

    @Volatile
    private var conn = newConnection()

    @Volatile private var hasRegistration = false
    private val bindBusy =
        java.util.concurrent.atomic
            .AtomicBoolean()

    @Volatile private var timeouts = 0

    val waitingForInput: Boolean
        get() {
            val since = bindingSince
            val overdue = binding && since > 0L && android.os.SystemClock.uptimeMillis() - since >= BIND_STUCK_TIMEOUT_MS
            return service == null && (timeouts > 0 || overdue)
        }

    /** Coalesce touch bursts. Never queue a Binder call per MOVE. */
    fun retryAsync(
        context: Context,
        manual: Boolean = false,
    ) {
        if (service != null || bindBusy.get()) return
        val now = android.os.SystemClock.uptimeMillis()
        if (!manual && (now - lastBindAttemptAt < BIND_THROTTLE_MS || (binding && now - bindingSince < BIND_STUCK_TIMEOUT_MS))) return
        val app = context.applicationContext
        appContext = app
        if (!bindBusy.compareAndSet(false, true)) return
        Bg.run("input-recovery") {
            try {
                addBinderListeners()
                ensureLocked(app, manual)
            } finally {
                bindBusy.set(false)
            }
        }
    }

    private fun newConnection(): ServiceConnection =
        object : ServiceConnection {
            override fun onServiceConnected(
                name: ComponentName?,
                binder: IBinder?,
            ) {
                // WARNING: this callback is posted by the Shizuku library to the **main thread** (ShizukuServiceConnection uses
                // new Handler(Looper.getMainLooper())). So **never make blocking calls** here:
                // ping() is a cross-process binder call and can block for hundreds of ms or more when the service process is busy
                // (creating displays/injecting); once the main thread is blocked, all later callbacks queue up and
                // binding stays true forever
                // - the "injection always deadlocks" chain pinned down on a real K60E on 2026-10-22.
                if (this !== conn || binder == null || ownMode()) return
                adopt(binder)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (this !== conn || ownMode()) return
                diag("service disconnected", force = true)
                service = null
                binding = false
                bindingSince = 0L
            }
        }

    /** Takes a service binder into use, whoever started the process. No blocking calls, see onServiceConnected. */
    private fun adopt(binder: IBinder) {
        val bound = ICarInput.Stub.asInterface(binder)
        timeouts = 0
        service = bound
        binding = false
        bindingSince = 0L
        Bg.run("shizuku-ping") {
            val ok =
                try {
                    bound?.ping() == true
                } catch (_: Throwable) {
                    false
                }
            diag("connected ping=$ok", force = true)
            if (!ok) {
                // Clear only if this is still the result of the current bind (a rebind may have succeeded meanwhile)
                if (service === bound) {
                    service = null
                    binding = false
                }
            } else {
                // After a successful bind, reap leftover old-version processes (virtual displays they hold cannot be released
                // across processes; only reaping the process makes them disappear). Runs on a background
                // thread: it contains shell ps/kill.
                reapStaleUserServices()
            }
        }
    }

    // ---- DroidCar's own shell process instead of Shizuku (OwnShell) ----

    private fun ownMode(): Boolean = appContext?.let { ShellMode.of(it) == ShellMode.WIRELESS } == true

    internal fun onOwnServerReady(app: Context) {
        appContext = app
        binding = false
        bindingSince = 0L
        lastBindAttemptAt = 0L
        ensureInternal(app)
    }

    /** The :car_input process is a process of its own and lives on; only commands stop until the server is back. */
    internal fun onOwnServerGone() {
        diag(
            "our shell process ended - commands unavailable, touch service ${if (service != null) "still connected" else "down"}",
            force = true,
        )
        binding = false
        bindingSince = 0L
    }

    internal fun onOwnService(binder: IBinder) {
        if (service?.asBinder() === binder) return
        runCatching {
            binder.linkToDeath({
                if (service?.asBinder() === binder) {
                    diag("service disconnected", force = true)
                    service = null
                    binding = false
                    bindingSince = 0L
                }
            }, 0)
        }.onFailure { return }
        adopt(binder)
    }

    internal fun onModeChanged(app: Context) {
        appContext = app
        service = null
        binding = false
        bindingSince = 0L
        lastBindAttemptAt = 0L
        timeouts = 0
        ensure(app)
    }

    /** See [serviceVersion]. */
    internal fun appVersion(app: Context): Int {
        appContext = app
        return serviceVersion()
    }

    /** Time of the last bind attempt (prevents high-frequency retries). */
    @Volatile
    private var lastBindAttemptAt = 0L

    /** Time the current bind was issued (used to judge "callback is very late"; 0 = no bind in progress). */
    @Volatile
    private var bindingSince = 0L

    /**
     * Ensures the UserService is bound. May be called at high frequency: when the service is null and >1.5s since
     * the last attempt it rebinds
     * (after a phone/Shizuku restart the binder may be lost while the process lingers, so the connection must be rebuilt actively).
     *
     * **This method may be called on the main thread** (MainActivity's startup probe), and bindUserService is
     * a synchronous binder call, so it is posted to the background and the main thread only hands it off.
     */
    fun ensure(context: Context) {
        val app = context.applicationContext
        appContext = app
        addBinderListeners()
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            // No binder call on the main thread: the callback itself also runs on the main Looper, so blocking here would self-lock
            Bg.run("shizuku-bind") { ensureInternal(app) }
            return
        }
        ensureInternal(app)
    }

    /**
     * Called when the Shizuku server itself stopped [STOPS_FOR_HINT] times within [STOPS_WINDOW_MS] (at most once per
     * [STOPS_HINT_GAP_MS]): the phone keeps killing it. On the Xiaomi of issue #11 (Android 17, 2026-12-18) it exited
     * every 20-50 s for hours, so DroidCar had no touch service, no phone visibility and no audio route most of the
     * time; the log said only that the server restarted. The hint says what the owner can change in the phone settings.
     */
    @Volatile
    var onServerKeepsStopping: (() -> Unit)? = null

    private val serverDeaths = ArrayDeque<Long>()
    private var lastStopsHint = 0L

    private fun noteServerDeath() {
        val now = android.os.SystemClock.elapsedRealtime()
        val tell =
            synchronized(serverDeaths) {
                serverDeaths.addLast(now)
                while (serverDeaths.isNotEmpty() && now - serverDeaths.first() > STOPS_WINDOW_MS) serverDeaths.removeFirst()
                val due = serverDeaths.size >= STOPS_FOR_HINT && (lastStopsHint == 0L || now - lastStopsHint > STOPS_HINT_GAP_MS)
                if (due) lastStopsHint = now
                due
            }
        if (tell) {
            diag("the Shizuku server stopped ${serverDeaths.size} times within 10 min - the phone keeps killing it", force = true)
            onServerKeepsStopping?.invoke()
        }
    }

    @Synchronized
    private fun addBinderListeners() {
        if (binderListenerAdded) return
        binderListenerAdded = true
        try {
            rikka.shizuku.Shizuku.addBinderReceivedListener {
                // The Shizuku server came (back) up: the old connection is necessarily dead, allow one rebind
                if (ownMode()) return@addBinderReceivedListener
                diag("Shizuku binder ready - rebinding UserService", force = true)
                binding = false
                bindingSince = 0L
                lastBindAttemptAt = 0L
                appContext?.let { Bg.run("shizuku-bind") { ensureInternal(it) } }
            }
            rikka.shizuku.Shizuku.addBinderDeadListener {
                if (ownMode()) return@addBinderDeadListener
                diag("Shizuku binder disconnected (server exited/restarted) - touch injection temporarily unavailable", force = true)
                service = null
                binding = false
                bindingSince = 0L
                noteServerDeath()
            }
        } catch (error: Throwable) {
            // Without these listeners a restarted server is never bound again
            diag("Shizuku listeners not registered: $error", force = true)
        }
    }

    private fun ensureInternal(app: Context) {
        if (!bindBusy.compareAndSet(false, true)) return
        try {
            ensureLocked(app, false)
        } finally {
            bindBusy.set(false)
        }
    }

    private fun ensureLocked(
        app: Context,
        manual: Boolean,
    ) {
        if (service != null) return
        val now = android.os.SystemClock.uptimeMillis()
        // 1.5s throttle: while Shizuku is frozen by the system a bind fails silently and must be restored quickly after thaw
        if (!manual && now - lastBindAttemptAt < BIND_THROTTLE_MS) return
        // **Reissue only when we have waited too long.** The old code judged "stuck" at a fixed 1.5s and, before rebinding, called
        // unbindUserService(remove=true), which **kills the just-started service process**:
        //   Shizuku's connected callback is posted to the main thread -> a busy main thread delays it ->
        //   after 1.5s judged "stuck" -> process killed -> respawned -> callback late again -> killed again ...
        // This is self-sustaining flapping that never converges (2026-10-22 real K60E: 1700+ injection failures,
        // a "bind stuck state cleared" line every 2~3 seconds).
        // Now: the wait window is widened to 8s and we **never kill the service process here** (rebinding is idempotent,
        // Shizuku calls back the binder of an already-running service again).
        if (binding) {
            val waited = if (bindingSince == 0L) 0L else now - bindingSince
            if (!manual && !shouldRebind(binding = true, waitedMs = waited, stuckTimeoutMs = BIND_STUCK_TIMEOUT_MS)) {
                // Still within the normal wait: no log, no interruption
                return
            }
            if (!manual) timeouts++
            binding = false
            diag(
                "bind wait ${waited}ms still no callback - reissuing (service process not killed)",
                force = true,
            )
            if (timeouts == STUCK_PROCESS_TIMEOUTS) Bg.run("car-input-stuck") { killUnansweringService() }
        }
        lastBindAttemptAt = now
        val gate = ShizukuGate.state(app)
        if (gate != ShizukuGate.State.READY) {
            diag("bind paused: state=$gate")
            return
        }
        binding = true
        bindingSince = now
        if (ownMode()) {
            diag("asking our shell process for the touch service")
            OwnShell.bindCarInput(app)
            return
        }
        try {
            val args =
                userServiceArgs ?: rikka.shizuku.Shizuku
                    .UserServiceArgs(
                        // Package name is taken at runtime (do not hard-code it): follows automatically after a rename
                        ComponentName(app.packageName, CarInputServiceImpl::class.java.name),
                    ).processNameSuffix("car_input")
                    .debuggable(true)
                    // Version is the APK lastUpdateTime (see the serviceVersion note)
                    .version(serviceVersion())
                    .also { userServiceArgs = it }
            // **Never unbindUserService(remove=true)**: that parameter kills the remote service process.
            // The old code called it before every retry -> killed the just-spawned process -> the callback never arrived
            // -> retry and kill again, self-sustaining flapping (one root cause of the 2026-10-22 K60E injection deadlock).
            // #4: the SDK reuses a cached callback even after many silent retries. Detach only
            // the registration (remove=false), never the shell process that owns our displays.
            if (service != null) {
                binding = false
                bindingSince = 0L
                return
            }
            if (refreshRegistration(timeouts, manual) && hasRegistration) {
                val old = conn
                conn = newConnection()
                runCatching { rikka.shizuku.Shizuku.unbindUserService(args, old, false) }
                    .onFailure { diag("callback detach failed: ${it.message}", force = true) }
                diag("refreshing input callback after $timeouts timeouts manual=$manual", force = true)
            }
            val registration = conn
            rikka.shizuku.Shizuku.bindUserService(args, registration)
            hasRegistration = true
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                if (service == null &&
                    conn === registration &&
                    binding &&
                    bindingSince == now &&
                    timeouts < 3 &&
                    io.github.ezn24.droidcar.SessionController
                        .isSessionRunning()
                ) {
                    retryAsync(app)
                }
            }, BIND_STUCK_TIMEOUT_MS + 100L)
            diag("bindUserService requested (waiting for callback, timeout ${BIND_STUCK_TIMEOUT_MS}ms)")
        } catch (e: Throwable) {
            binding = false
            bindingSince = 0L
            diag("bindUserService failed: ${e.message}")
        }
    }

    /**
     * UserService version = APK lastUpdateTime (seconds). Shizuku reuses the resident service process by
     * "component + process name + version": with a hard-coded version a reinstalled APK does not change the process, and
     * the reused old process still runs the old dex so new code silently has no effect (2026-10-15 field test: the root cause of
     * trusted-display flags staying at the old 0x448 after adding SUPPORTS_IME; force-stop cannot kill these shell
     * processes, so they pile up).
     * lastUpdateTime always changes on reinstall -> a new process is always started; constant when the APK is
     * unchanged -> the resident process is reused normally.
     */
    private fun serviceVersion(): Int =
        try {
            val pm = appContext?.packageManager ?: return 15

            @Suppress("DEPRECATION")
            val info = pm.getPackageInfo(appContext!!.packageName, 0)
            (info.lastUpdateTime / 1000L).toInt()
        } catch (_: Throwable) {
            15 // Fallback: continues the historical hand-written version sequence, guaranteed not below 14
        }

    private const val TAG = "CarInputClient"

    /**
     * Minimum interval between two bind attempts (a bind fails silently while Shizuku is frozen, and must be restored
     * quickly after thaw).
     */
    private const val BIND_THROTTLE_MS = 1_500L

    /**
     * Upper bound on waiting before judging "this bind is stuck".
     *
     * Must be far larger than the normal callback delay: Shizuku's connected callback is posted to the main thread, and the service
     * process itself must spawn + load dex (slower for debug builds). The old 1.5s value equalled the throttle window, causing the
     * self-sustaining "issue -> judged dead after 1.5s -> kill process -> retry" flapping (2026-10-22 field test: a
     * line every 2~3 seconds).
     */
    private const val BIND_STUCK_TIMEOUT_MS = 8_000L

    private const val STOPS_FOR_HINT = 3
    private const val STOPS_WINDOW_MS = 10 * 60_000L
    private const val STOPS_HINT_GAP_MS = 30 * 60_000L

    /** Binds without a callback (about 8 s each) before a hung service process is killed, see killUnansweringService. */
    private const val STUCK_PROCESS_TIMEOUTS = 6
}

/**
 * Pure function for "should this bind be judged stuck and reissued" (core of [CarInputClient]'s bind state machine).
 *
 * Extracted as a pure function to pin down a regression found on a real device (2026-10-22 Redmi K60E): the old code
 * judged stuck unconditionally at "at least 1.5s since the last issue", **and that window is the same order as the normal
 * callback delay**: Shizuku's connected callback is posted to the main thread and the service process must also spawn +
 * load dex, so 1.5s is often not enough. After judging dead the old code also called `unbindUserService(remove=true)` and
 * killed the just-started service process, so "issue -> judged dead -> kill -> reissue" never converged and touch injection
 * was dead from the first touch (the log showed "bind stuck state cleared" every 2~3 seconds).
 *
 * @param binding whether a bind is currently in progress
 * @param waitedMs how long this bind has been waiting (ignored when [binding] is false)
 * @return true = reissue; false = keep waiting (or already idle and may issue)
 */
internal fun shouldRebind(
    binding: Boolean,
    waitedMs: Long,
    stuckTimeoutMs: Long,
): Boolean = !binding || waitedMs >= stuckTimeoutMs

internal fun refreshRegistration(
    timeouts: Int,
    manual: Boolean,
): Boolean = manual || (timeouts > 0 && timeouts % 3 == 0)
