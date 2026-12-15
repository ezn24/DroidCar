package io.github.ezn24.droidcar.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import io.github.ezn24.droidcar.launcher.settings.DisplayPrefs
import io.github.ezn24.droidcar.shizuku.CarInputClient
import io.github.ezn24.droidcar.shizuku.Shell
import io.github.ezn24.droidcar.util.Bg

/**
 * Always-on + dim overlay: a lock-screen-avoidance scheme replacing screen-off.
 *
 * In the car scenario a phone lock screen freezes input on non-default displays (a hard system boundary), and a secure lock cannot be
 * dismissed by commands.
 * This scheme keeps the screen from ever turning off (screen timeout set very large, original value restored on disconnect),
 * and after 45 seconds without interaction covers it with a black full-screen View at the lowest backlight (imitating screen-off);
 * touching anywhere on the phone or pressing a volume key removes it and restarts the timer. The panel itself is powered down
 * only with "real screen-off" on.
 *
 * Touch probe: a 1px window + FLAG_WATCH_OUTSIDE_TOUCH captures real touches anywhere on screen (including third-party apps),
 * used only to reset the timer; it never intercepts or consumes events.
 */
object ScreenDimmer {
    /**
     * Minimum refresh rate the session windows ask the phone panel for. Apps on the car's virtual displays draw on the phone
     * panel's vsync: with an LTPO panel idling under a static (dim) screen it dropped to 30 Hz and the car desktop paged at
     * ~34 fps (dumpsys display: allowed 10-30 Hz, 2026-11-26). It is a minimum, set only while a car session runs: the first
     * version used preferredRefreshRate = 60 on the always-present touch probe, which pinned the whole phone to 60 Hz instead
     * of 120 Hz whenever the app was alive and made the phone feel laggy. While the phone is really locked (dozing) the system
     * caps the panel at 30 Hz regardless.
     */
    private const val SESSION_MIN_REFRESH_HZ = 60f

    /** WindowManager.LayoutParams.preferredMinDisplayRefreshRate (@hide, API 30+): read reflectively, null when missing. */
    private val minRefreshField =
        runCatching {
            WindowManager.LayoutParams::class.java.getField("preferredMinDisplayRefreshRate")
        }.getOrNull()

    private fun applyRefreshFloor(
        params: WindowManager.LayoutParams,
        active: Boolean,
        cover: Boolean,
    ) {
        val field = minRefreshField
        val applied = field != null && runCatching { field.setFloat(params, if (active) SESSION_MIN_REFRESH_HZ else 0f) }.isSuccess
        // On Samsung the hidden minimum is unavailable. A fixed vote on the 1px probe
        // also limits foreground apps on a 120 Hz phone. Only the idle cover needs that fallback.
        params.preferredRefreshRate = fallbackRefreshRate(active, cover, applied)
    }

    /** Re-applies the refresh floor to both session windows (session start / end). */
    private fun updateRefreshFloor() {
        val wm = windowManager ?: return
        for (view in listOfNotNull(dimView, watchView)) {
            val params = view.layoutParams as? WindowManager.LayoutParams ?: continue
            applyRefreshFloor(params, sessionActive, cover = view === dimView)
            runCatching { wm.updateViewLayout(view, params) }
        }
    }

    private const val TAG = "ScreenDimmer"
    private const val IDLE_TIMEOUT_MS = 45_000L
    private const val PROXIMITY_NEAR_CM = 5f
    private const val TIMEOUT_MAX = 2_147_483_647

    /** Controlled by a setting (default on). */
    @Volatile
    var enabled: Boolean = true

    /**
     * Master switch for the automatic dim overlay (45s idle fake screen-off / dim). The remote-debug variant sets it false
     * at Application start: troubleshooting needs a live view of the phone screen, and "going black after a while" hides exactly
     * the scene being investigated (user request 2026-10-24); always-on is unaffected, as is manual fake screen-off (the
     * force path of [enterDimNow]).
     */
    @Volatile
    var autoDimAllowed: Boolean = true

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var manualDimActive = false

    private val timeoutExecutor =
        java.util.concurrent.Executors.newSingleThreadExecutor { task ->
            Thread(task, "screen-timeout").apply { isDaemon = true }
        }
    private var windowManager: WindowManager? = null
    private var handler: Handler? = null
    private var dimView: View? = null
    private var watchView: View? = null

    @Volatile
    private var dimShown = false

    /**
     * True fake screen-off: the physical panel has been powered down by us (SurfaceControl POWER_MODE_OFF).
     * Power is restored on the teardown paths only when this object set the flag; on a real system sleep (power key) the
     * SCREEN_OFF broadcast clears it, after which the panel belongs to DisplayPowerController, so do not fight it.
     */
    @Volatile
    private var panelOffByUs = false

    /**
     * We powered the panel down at some point since the last screen-on. Survives the SCREEN_OFF hand-back so that the next
     * SCREEN_ON can force power mode NORMAL once more: the system only re-powers what it believes it turned off, and a black
     * screen after unlocking was reported after a power-key sleep from the cut state (2026-11-30).
     */
    @Volatile
    private var panelCutSinceWake = false

    private var screenOffReceiver: BroadcastReceiver? = null

    /**
     * Whether a casting session is currently active.
     *
     * **Auto dim and always-on apply only during a session** (user feedback 2026-10-19):
     * the app attaches at launch (so "manual fake screen-off" is always available), but a head-unit-side disconnect
     * (`VideoSender.onEnded`) does not release VirtualLauncher and the 45s dim timer keeps running,
     * which showed up as "the session ended long ago, then the phone screen suddenly goes black". So automatic scheduling
     * must be session-driven; manual [enterDimNow] is exempt (explicit user action).
     */
    @Volatile
    private var sessionActive = false

    private val showRunnable = Runnable { showDim() }

    /** Dim show/hide listeners (called on the main thread): when the phone UI is covered it should stop its own animations/polling, or it keeps drawing under the overlay. */
    private val coverListeners = java.util.concurrent.CopyOnWriteArrayList<(Boolean) -> Unit>()

    fun addCoverListener(listener: (Boolean) -> Unit) {
        coverListeners.add(listener)
    }

    fun removeCoverListener(listener: (Boolean) -> Unit) {
        coverListeners.remove(listener)
    }

    /** Whether the phone screen is currently covered by the dim overlay (including physical panel powered down). */
    fun isCovering(): Boolean = dimShown

    private fun notifyCover(covered: Boolean) {
        coverListeners.forEach { runCatching { it(covered) } }
    }

    /** Session start/stop (called by SessionController when streaming starts/stops). */
    fun isSessionActive(): Boolean = sessionActive

    fun setSessionActive(active: Boolean) {
        if (sessionActive == active) return
        sessionActive = active
        handler?.post { updateRefreshFloor() }
        val ctx = appContext ?: return
        val h = handler
        if (active) {
            if (!enabled) return
            syncScreenTimeout(ctx)
            h?.post { schedule() }
            Log.i("CarPlaySender", "DIMMER: session started -- always-on/auto dim in effect (dims after ${IDLE_TIMEOUT_MS / 1000}s idle)")
        } else {
            h?.removeCallbacks(showRunnable)
            manualDimActive = false
            // If the dim overlay is covering when the session ends (head unit disconnected by itself), remove it at once so the user sees
            // the normal phone UI
            h?.post {
                hideDim()
                ensureGesturesUnlocked()
            }
            restorePanelIfNeeded()
            syncScreenTimeout(ctx)
            Log.i("CarPlaySender", "DIMMER: session ended -- auto dim stopped, screen timeout restore scheduled")
        }
    }

    fun attach(context: Context) {
        if (appContext != null) {
            // Already attached: if this is an "enable" toggle, complete always-on and the auto timer (the touch probe was already attached)
            if (enabled && sessionActive) {
                syncScreenTimeout(context)
                handler?.post { schedule() }
            }
            return
        }
        if (!Settings.canDrawOverlays(context)) {
            Log.w(TAG, "Overlay permission missing, dim/touch probe unavailable (always-on unavailable)")
            appContext = context.applicationContext
            windowManager = null
            handler = Handler(Looper.getMainLooper())
            return
        }
        appContext = context.applicationContext
        windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        handler = Handler(Looper.getMainLooper())
        // Always-on is switched on only during a session: attach at app launch does not set the screen timeout to "never",
        // otherwise the phone never sleeps while unconnected (and it would not be restored after a head-unit disconnect either).
        if (enabled && sessionActive) syncScreenTimeout(context)
        handler?.post {
            addWatcher()
            registerScreenOffReceiver(context)
            if (enabled && sessionActive) schedule()
        }
        if (!enabled) {
            Log.i("CarPlaySender", "DIMMER: touch probe started (always-on/dim off)")
        } else if (sessionActive) {
            Log.i("CarPlaySender", "DIMMER: started (always-on + dim after ${IDLE_TIMEOUT_MS / 1000}s idle, double tap to restore)")
        } else {
            Log.i("CarPlaySender", "DIMMER: touch probe started (not casting -- always-on/auto dim take effect after a session starts)")
        }
    }

    /** Turn off always-on/dim but keep the touch probe (no window rebuild needed when re-enabled). */
    fun disableDim() {
        enabled = false
        val ctx = appContext ?: return
        syncScreenTimeout(ctx)
        handler?.removeCallbacks(showRunnable)
        handler?.post { hideDim() }
        restorePanelIfNeeded()
        Log.i("CarPlaySender", "DIMMER: always-on/dim turned off (touch probe kept)")
    }

    /**
     * Whether auto dim should be in effect (pure function, see [shouldAutoDim]).
     *
     * Split out for unit tests: if any of the three is false it must **not** show the dim overlay. The user-reported bug was
     * exactly "session ended (sessionActive=false) but the timer still running", the phone screen going black for no reason.
     */
    fun shouldAutoDim(
        enabled: Boolean,
        sessionActive: Boolean,
        attached: Boolean,
    ): Boolean = enabled && sessionActive && attached

    fun detach() {
        val h = handler
        handler = null
        // The session flag must be cleared too: otherwise the next attach (app launched while unconnected) would reuse the previous
        // true and schedule at once, bringing back the old "auto dim without a session" problem.
        sessionActive = false
        manualDimActive = false
        restorePanelIfNeeded()
        appContext?.let { unregisterScreenOffReceiver(it) }
        h?.removeCallbacksAndMessages(null)
        val wm = windowManager
        val dim = dimView
        val watch = watchView
        dimView = null
        watchView = null
        dimShown = false
        windowManager = null
        h?.post {
            dim?.let { v -> runCatching { wm?.removeView(v) } }
            watch?.let { v -> runCatching { wm?.removeView(v) } }
        }
        val ctx = appContext
        appContext = null
        if (ctx != null) syncScreenTimeout(ctx)
        Log.i("CarPlaySender", "DIMMER: stopped (screen timeout restore scheduled)")
    }

    /** Whether the dim overlay is ready (attach completed and overlay capability present). */
    fun isAttached(): Boolean = handler != null && windowManager != null

    /** Enter manual fake screen-off (triggered by the main page button; a double tap on the cover or a volume key restores). */
    fun enterDimNow() {
        val h = handler ?: return
        // Permission missing at attach but granted later: build the window manager and touch probe here
        if (windowManager == null) {
            val ctx = appContext ?: return
            if (!android.provider.Settings.canDrawOverlays(ctx)) return
            windowManager = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            h.post { addWatcher() }
        }
        h.post { showDim(force = true) }
    }

    /** Called on a physical touch (any app/UI) or a dim overlay tap: resets the auto-dim timer. */
    fun onUserInteraction() {
        val h = handler ?: return
        if (panelOffByUs) {
            // Wake-up under true fake screen-off: power the panel first, then remove the overlay (otherwise the user sees a black screen)
            restorePanelIfNeeded()
        }
        if (dimShown) hideDim() else ensureGesturesUnlocked()
        if (enabled && sessionActive) schedule()
    }

    private fun schedule() {
        if (!sessionActive) return
        handler?.removeCallbacks(showRunnable)
        handler?.postDelayed(showRunnable, IDLE_TIMEOUT_MS)
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility") // the cover is a wake surface, not a button
    private fun showDim(force: Boolean = false) {
        // The automatic path needs an active session: never show the dim overlay once the session has ended (especially a head-unit
        // disconnect)
        if (!force && !shouldAutoDim(enabled, sessionActive, isAttached())) return
        // remote debug variant: automatic fake screen-off/dim is never scheduled (troubleshooting needs the screen); the manual path is
        // unrestricted
        if (!force && !autoDimAllowed) return
        // The idle timer must not cover a locked or sleeping phone: the probe sees no touches on the lock screen, so the timer
        // ran out there and the user unlocked into a black cover (user report 2026-12-06, S24)
        if (!force && !phoneInUse()) {
            // Screen on over the lock screen: try again later instead of dropping the timer. Dropping it left the phone
            // lit at the session's "never" timeout whenever it came back without an unlock (USER_PRESENT), e.g. woken
            // within the auto-lock delay, until someone touched it.
            if (isInteractive()) schedule()
            return
        }
        val ctx = appContext
        if (ctx == null) {
            android.util.Log.w("ScreenDimmer", "showDim: appContext is null (attach did not run)")
            return
        }
        val wm = windowManager
        if (wm == null) {
            android.util.Log.w("ScreenDimmer", "showDim: windowManager is null (overlay permission missing?)")
            return
        }
        if (dimShown) return
        val view =
            View(ctx).apply {
                // Pure black (OLED pixels off) with the backlight at its floor: the panel stays powered, so touch keeps
                // working on every phone (a powered-down panel took the S24's touch with it, 2026-11-30)
                setBackgroundColor(Color.BLACK)
                isClickable = true
                // Double tap wakes; every other touch is swallowed (pocket guard). Any single touch used to wake, so a
                // phone in a pocket or bag woke itself and the touches went on to the apps under the cover.
                val taps = DoubleTapWake(ctx) { wakeFromCover("double tap") }
                setOnTouchListener { _, event ->
                    taps.onTouch(event)
                    true
                }
            }
        val params =
            WindowManager
                .LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.OPAQUE,
                ).apply {
                    applyRefreshFloor(this, sessionActive, cover = true)
                    screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_OFF
                }
        runCatching { wm.addView(view, params) }
            .onSuccess {
                dimView = view
                dimShown = true
                if (force && !sessionActive) {
                    manualDimActive = true
                    syncScreenTimeout(ctx)
                }
                notifyCover(true)
                startWakeKeys()
                startProximity(ctx)
                lockSystemGestures(true)
                // Cutting panel power (SurfaceControl POWER_MODE_OFF) only with "real screen-off" on. It used to happen on
                // every dim, against that setting's default-off: on the S24 the touch went dark with the panel, the cover
                // could not be tapped away, and the power key then really slept the phone.
                val cutPanel = DisplayPrefs.screenOffOnConnect(ctx)
                log("cover shown (${if (force) "manual" else "idle"}, panel ${if (cutPanel) "to be cut" else "kept on"})")
                if (cutPanel) setPanelPower(false)
            }.onFailure { Log.w(TAG, "Failed to add dim overlay: ${it.message}") }
    }

    // ---- Pocket guard: double tap to wake, proximity, locked system gestures ----

    private fun wakeFromCover(how: String) {
        if (!dimShown) return
        if (near) {
            log("$how ignored: proximity sensor covered")
            return
        }
        log("woken by $how")
        onUserInteraction()
    }

    /**
     * Two short taps close together in time and place; a swipe, a long press, a second finger (a palm) or a slow
     * second tap starts over. Taps only: any brush of fabric would pass a "two touches" rule.
     */
    private class DoubleTapWake(
        context: Context,
        private val onDoubleTap: () -> Unit,
    ) {
        private val slop =
            android.view.ViewConfiguration
                .get(context)
                .scaledTouchSlop
                .toFloat()
        private val doubleSlop =
            android.view.ViewConfiguration
                .get(context)
                .scaledDoubleTapSlop
                .toFloat()
        private val doubleTimeout =
            android.view.ViewConfiguration
                .getDoubleTapTimeout()
                .toLong()
        private var downAt = 0L
        private var downX = 0f
        private var downY = 0f
        private var valid = false
        private var lastTapAt = 0L
        private var lastX = 0f
        private var lastY = 0f

        fun onTouch(e: MotionEvent) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downAt = e.eventTime
                    downX = e.x
                    downY = e.y
                    valid = true
                }

                MotionEvent.ACTION_POINTER_DOWN -> {
                    valid = false
                    lastTapAt = 0L
                }

                MotionEvent.ACTION_MOVE ->
                    if (Math.hypot((e.x - downX).toDouble(), (e.y - downY).toDouble()) > slop) valid = false

                MotionEvent.ACTION_UP -> {
                    if (!valid || e.eventTime - downAt > TAP_MAX_MS) {
                        lastTapAt = 0L
                        return
                    }
                    val second =
                        lastTapAt != 0L &&
                            downAt - lastTapAt <= doubleTimeout &&
                            Math.hypot((downX - lastX).toDouble(), (downY - lastY).toDouble()) <= doubleSlop
                    if (second) {
                        lastTapAt = 0L
                        onDoubleTap()
                    } else {
                        lastTapAt = e.eventTime
                        lastX = downX
                        lastY = downY
                    }
                }

                MotionEvent.ACTION_CANCEL -> {
                    valid = false
                    lastTapAt = 0L
                }
            }
        }

        private companion object {
            const val TAP_MAX_MS = 300L
        }
    }

    /** Proximity covered (pocket, bag, face down on a seat): no wake by taps or keys. Read only while the cover is up. */
    @Volatile
    private var near = false
    private var proximityListener: android.hardware.SensorEventListener? = null

    private fun startProximity(ctx: Context) {
        if (proximityListener != null) return
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as? android.hardware.SensorManager ?: return
        val sensor = sm.getDefaultSensor(android.hardware.Sensor.TYPE_PROXIMITY) ?: return
        val listener =
            object : android.hardware.SensorEventListener {
                override fun onSensorChanged(event: android.hardware.SensorEvent) {
                    // Most proximity sensors are binary: near reads below the maximum range
                    val nowNear = event.values[0] < minOf(sensor.maximumRange, PROXIMITY_NEAR_CM)
                    if (nowNear != near) {
                        near = nowNear
                        log("proximity ${if (nowNear) "covered" else "clear"}")
                    }
                }

                override fun onAccuracyChanged(
                    sensor: android.hardware.Sensor,
                    accuracy: Int,
                ) = Unit
            }
        if (sm.registerListener(listener, sensor, android.hardware.SensorManager.SENSOR_DELAY_NORMAL, handler)) {
            proximityListener = listener
        }
    }

    private fun stopProximity() {
        val listener = proximityListener ?: return
        proximityListener = null
        near = false
        val sm = appContext?.getSystemService(Context.SENSOR_SERVICE) as? android.hardware.SensorManager
        sm?.unregisterListener(listener)
    }

    private fun isInteractive(): Boolean =
        (appContext?.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager)?.isInteractive != false

    /** Screen on and not on the lock screen. */
    private fun phoneInUse(): Boolean {
        val ctx = appContext ?: return true
        val power = ctx.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        val keyguard = ctx.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
        return power?.isInteractive != false && keyguard?.isKeyguardLocked != true
    }

    /** Ties the service's gesture lock to this process: if DroidCar dies, the service lifts the lock. */
    private val gestureLockClient = android.os.Binder()

    /**
     * Notification shade, quick settings, home / recents swipe and back gesture locked while the cover is up: the cover
     * swallows touches, but those system gestures pass over any app window (a pocket could pull the shade or go home).
     */
    private fun lockSystemGestures(locked: Boolean) {
        gestureLockWanted = locked
        // One serial executor applying the latest wish: two Bg.run threads (lock when the cover came up, unlock when it went)
        // could run in either order, and an unlock that overtook its lock left the shade, home and back gestures locked
        // with no cover on screen (user report 2026-12-06, S24, after leaving the car with the session still up).
        gestureLockExecutor.execute {
            val want = gestureLockWanted
            if (want == gestureLockApplied) return@execute
            val ok =
                runCatching { CarInputClient.service?.setSystemGesturesLocked(want, gestureLockClient) == true }
                    .getOrDefault(false)
            // An unlock that failed stays "locked" so the next chance (any interaction, session end) tries again
            gestureLockApplied = if (ok) want else !want && gestureLockApplied
            log("system gestures ${if (want) "lock" else "unlock"} ${if (ok) "ok" else "failed"}")
        }
    }

    /** Lifts a gesture lock left without a cover; cheap when nothing is locked. */
    private fun ensureGesturesUnlocked() {
        if (!dimShown && (gestureLockApplied || gestureLockWanted)) lockSystemGestures(false)
    }

    @Volatile private var gestureLockWanted = false

    /** What the service last confirmed (a lock dies with our process or the service, so a new process starts unlocked). */
    @Volatile private var gestureLockApplied = false

    private val gestureLockExecutor =
        java.util.concurrent.Executors
            .newSingleThreadExecutor { r -> Thread(r, "dimmer-gestures").apply { isDaemon = true } }

    private fun log(message: String) =
        io.github.ezn24.droidcar.SessionController
            .appendLog("DIMMER: $message")

    // ---- Volume keys wake the phone from the cover (read in the Shizuku service, see ICarInput.awaitWakeKey) ----

    @Volatile
    private var wakeKeyThread: Thread? = null

    /** A dedicated thread waits on the service while the cover is up; it ends on its own once the cover is gone. */
    private fun startWakeKeys() {
        if (wakeKeyThread?.isAlive == true) return
        wakeKeyThread =
            Thread({
                while (dimShown) {
                    val svc = CarInputClient.service ?: break
                    // Old service without the method (mid-update) throws: give up on keys for this cover
                    val key = runCatching { svc.awaitWakeKey(30_000) }.getOrDefault(-1)
                    if (key < 0) {
                        log("volume-key wake unavailable")
                        break
                    }
                    if (key > 0 && dimShown) {
                        if (near) continue // a key pressed in a pocket or bag
                        handler?.post { wakeFromCover("volume key") }
                        break
                    }
                }
            }, "dim-wake-keys").apply {
                isDaemon = true
                start()
            }
    }

    private fun stopWakeKeys() {
        Bg.run("dim-wake-keys-stop") { runCatching { CarInputClient.service?.stopWakeKeyWatch() } }
    }

    private fun hideDim() {
        val view = dimView ?: return
        dimView = null
        dimShown = false
        if (manualDimActive) {
            manualDimActive = false
            appContext?.let(::syncScreenTimeout)
        }
        runCatching { windowManager?.removeView(view) }
        notifyCover(false)
        stopWakeKeys()
        stopProximity()
        lockSystemGestures(false)
        log("cover removed")
    }

    /** 1px touch probe: captures DOWN events anywhere on screen to reset the timer, consumes nothing. */
    private fun addWatcher() {
        val ctx = appContext ?: return
        val wm = windowManager ?: return
        val view =
            View(ctx).apply {
                setOnTouchListener { _, event ->
                    // Under the cover only its double tap wakes (pocket guard)
                    if (!dimShown &&
                        (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_OUTSIDE)
                    ) {
                        onUserInteraction()
                    }
                    false
                }
            }
        val params =
            WindowManager
                .LayoutParams(
                    1,
                    1,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = 0
                    y = 0
                    applyRefreshFloor(this, sessionActive, cover = false)
                }
        runCatching { wm.addView(view, params) }
            .onSuccess { watchView = view }
            .onFailure { Log.w(TAG, "Failed to add touch probe: ${it.message}") }
    }

    // ---- True fake screen-off: cut/restore physical panel power at the SurfaceControl layer (via Shizuku UserService) ----

    /** Cut/restore panel power. The AIDL call is a blocking binder call, always run in the background; on failure stay in the dim-overlay state (old behavior). */
    private fun setPanelPower(on: Boolean) {
        Bg.run("dimmer-panel") {
            val svc = CarInputClient.service
            if (svc == null) {
                Log.i(TAG, "Panel power skipped (UserService not ready, dim overlay only)")
                return@run
            }
            val ok =
                runCatching { svc.setScreenPower(on) }
                    .onFailure { Log.w(TAG, "setScreenPower($on) call failed: $it") }
                    .getOrDefault(false)
            if (ok) {
                panelOffByUs = !on
                if (!on) panelCutSinceWake = true
                log("panel power ${if (on) "restored" else "cut"}")
            } else {
                log("panel power ${if (on) "on" else "off"} failed (ROM unsupported? cover only)")
            }
        }
    }

    /** Single exit for teardown paths: restore power only if "we cut it", to avoid fighting system power management for the panel. */
    private fun restorePanelIfNeeded() {
        if (panelOffByUs) setPanelPower(true)
    }

    /**
     * Exit for "true screen-off on connect" teardown (called by SessionController restore paths):
     * remove the overlay + restore panel power + clear the powered-down flag (idempotent: a harmless no-op if power was never cut).
     * Unlike [onUserInteraction], this is a **programmatic teardown** (switch off / session retired / startup recovery)
     * and does not reschedule the auto timer; while powered down the overlay carries touch detection (a double tap on it wakes the phone; the touch
     * IC was observed to keep working after panel power-off), so removing the overlay must happen together with restoring power.
     */
    fun exitPanelOff() {
        val h = handler ?: return
        panelOffByUs = false
        h.post {
            if (dimShown) hideDim()
            setPanelPower(true)
        }
    }

    /**
     * Lifecycle teardown for real sleep (power key) and unlock:
     * - SCREEN_OFF: hand the panel back to system power management (clear the flag), remove the overlay, stop the timer; the lock screen
     * itself is
     *   "cover + anti-mistouch", and a lingering overlay would become a leftover needing an extra tap after unlock (user test 2026-10-23).
     * - USER_PRESENT: reschedule the auto fake screen-off timer after unlock; fingerprint/face unlock produces no screen touch events,
     *   so the probe cannot see them, and without rescheduling here the timer stays stopped after unlock.
     */
    private fun registerScreenOffReceiver(context: Context) {
        if (screenOffReceiver != null) return
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    ctx: Context,
                    intent: Intent,
                ) {
                    when (intent.action) {
                        Intent.ACTION_SCREEN_OFF -> {
                            handler?.removeCallbacks(showRunnable)
                            if (panelOffByUs) {
                                panelOffByUs = false
                                log("real sleep while the panel was cut -- panel handed back to the system")
                            }
                            if (dimShown) {
                                handler?.removeCallbacks(showRunnable)
                                hideDim()
                                log("real sleep -- cover removed (the lock screen covers now)")
                            }
                        }

                        Intent.ACTION_SCREEN_ON -> {
                            if (panelCutSinceWake) {
                                panelCutSinceWake = false
                                log("screen on after a panel cut -- forcing panel power on")
                                setPanelPower(true)
                            }
                            if (dimShown && !panelOffByUs) {
                                // A cover left over from before the sleep must not greet the user as a black screen
                                handler?.removeCallbacks(showRunnable)
                                hideDim()
                            }
                            // SCREEN_OFF stopped the timer; a wake that needs no unlock (within the auto-lock delay,
                            // no lock set) sends no USER_PRESENT, so the timer has to restart here or the screen stays
                            // on at the session's "never" timeout
                            if (enabled && sessionActive && isAttached()) schedule()
                        }

                        Intent.ACTION_USER_PRESENT -> {
                            // Unlocking means the user wants the phone: never greet them with a cover
                            if (dimShown && !panelOffByUs) {
                                handler?.removeCallbacks(showRunnable)
                                hideDim()
                            }
                            ensureGesturesUnlocked()
                            if (enabled && sessionActive && isAttached()) {
                                schedule()
                                Log.i(TAG, "Unlocked -- rescheduling the auto fake screen-off timer")
                            }
                        }
                    }
                }
            }
        screenOffReceiver = receiver
        context.registerReceiver(
            receiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            },
        )
    }

    private fun unregisterScreenOffReceiver(context: Context) {
        screenOffReceiver?.let { runCatching { context.unregisterReceiver(it) } }
        screenOffReceiver = null
    }

    private const val TIMEOUT_BACKUP = "screen_off_timeout_backup"

    /** Serialize system writes and retain the original timeout until it is safe to clear. */
    fun syncScreenTimeout(context: Context) {
        val ctx = context.applicationContext
        timeoutExecutor.execute {
            val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
            val keepAwake = enabled && appContext != null && (sessionActive || manualDimActive)
            val hasBackup = prefs.contains(TIMEOUT_BACKUP)
            if (!keepAwake && !hasBackup) return@execute

            val current = readScreenTimeout()
            if (current == null) {
                Log.w(TAG, "Failed to read screen timeout, keeping the pending-restore record")
                return@execute
            }

            if (keepAwake) {
                if (current == TIMEOUT_MAX) return@execute
                if (!prefs.edit().putInt(TIMEOUT_BACKUP, current).commit()) {
                    Log.w(TAG, "Cannot save the original screen timeout, skipping always-on")
                    return@execute
                }
                val result = Shell.exec("settings put system screen_off_timeout $TIMEOUT_MAX")
                if (!result.ok) Log.w(TAG, "Failed to set always-on")
            } else {
                val backup = prefs.getInt(TIMEOUT_BACKUP, 60_000)
                // If the timeout changed outside DroidCar, keep the user's new setting.
                if (current == TIMEOUT_MAX &&
                    (!Shell.exec("settings put system screen_off_timeout $backup").ok || readScreenTimeout() != backup)
                ) {
                    Log.w(TAG, "Failed to restore screen timeout, will retry when Shizuku is available again")
                    return@execute
                }
                prefs.edit().remove(TIMEOUT_BACKUP).commit()
            }
        }
    }

    private fun readScreenTimeout(): Int? =
        Shell.exec("settings get system screen_off_timeout").let { result ->
            if (result.ok) result.output.trim().toIntOrNull() else null
        }
}

internal fun fallbackRefreshRate(
    active: Boolean,
    cover: Boolean,
    minimumApplied: Boolean,
): Float = if (active && cover && !minimumApplied) 60f else 0f
