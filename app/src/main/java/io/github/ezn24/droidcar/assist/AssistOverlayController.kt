package io.github.ezn24.droidcar.assist

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import io.github.ezn24.droidcar.audio.AssistantAudio
import io.github.ezn24.droidcar.audio.CarMicController
import io.github.ezn24.droidcar.launcher.VirtualLauncher
import io.github.ezn24.droidcar.launcher.settings.DisplayPrefs
import io.github.ezn24.droidcar.shizuku.CarInputClient
import io.github.ezn24.droidcar.shizuku.Shell
import io.github.ezn24.droidcar.util.Bg

/**
 * A voice key or assistant mic activity starts bounded window discovery. Native mode presents
 * the real task. Glow mode leaves phone windows alone and isolates car overlays from input.
 */
object AssistOverlayController {
    private var thread: HandlerThread? = null

    @Volatile private var handler: Handler? = null
    private var log: (String) -> Unit = {}

    /** The state below is read and written only on [thread]. */
    @Volatile private var polling = false
    private var misses = 0

    @Volatile private var micActive = false

    @Volatile private var mode = AssistantMode.OFF
    private var windowVisible = false
    private var lastActivity = 0L

    @Volatile private var cancelled = false

    @Volatile private var skipHandoffUntil = 0L
    private var handoffChecked = false

    private fun publish() {
        val now = android.os.SystemClock.uptimeMillis()
        val phase = if (cancelled) AssistantPhase.IDLE else assistantPhase(now < requestedUntil, micActive, windowVisible)
        if (mode == AssistantMode.GLOW) VirtualLauncher.setAssistantPhase(phase)
        VirtualLauncher.showAssistantCancel(!cancelled && (isOnCar() || (mode == AssistantMode.GLOW && phase != AssistantPhase.IDLE)))
    }

    private class MicRequest(
        val hotword: Boolean,
        val deadline: Long,
    ) {
        var idleChecks = 0
        var lookups = 0
        var scheduled = false
        var task = -1
    }

    @Volatile private var pendingMic: MicRequest? = null

    private fun hotwordActive(): Boolean? {
        val result =
            Shell.exec(
                "dumpsys audio | grep -E 'rec (start|stop|update).*pack:com.google.android.googlequicksearchbox' | tail -n 16",
                timeoutMs = 1500L,
            )
        return if (result.ok && result.output.isNotBlank()) googleHotwordOnly(result.output) else null
    }

    private fun tryHotwordHandoff() {
        val now = android.os.SystemClock.uptimeMillis()
        if (mode == AssistantMode.OFF || handoffChecked || cancelled || !micActive || now < skipHandoffUntil) return
        if (!carMicReady() || io.github.ezn24.droidcar.call.CallState.current != null) return
        handoffChecked = true
        if (hotwordActive() != true || cancelled || handler?.looper != android.os.Looper.myLooper()) return
        if (runCatching { CarInputClient.service?.isAssistantListening() }.getOrNull() != true) return
        skipHandoffUntil = now + 6000L
        pendingMic = MicRequest(true, now + 6000L)
        beginPolling()
    }

    private fun validRequest(request: MicRequest) =
        pendingMic === request &&
            !cancelled &&
            handler?.looper == android.os.Looper.myLooper() &&
            android.os.SystemClock.uptimeMillis() < request.deadline &&
            io.github.ezn24.droidcar.call.CallState.current == null &&
            (!request.hotword || carMicReady())

    private fun prepareMic(window: AssistWindow) {
        val request = pendingMic ?: return
        if (request.scheduled || !window.visible || !window.googleOverlay || window.taskId < 0 || !validRequest(request)) return
        if (request.task >= 0 && request.task != window.taskId) return
        request.task = window.taskId
        val display = VirtualLauncher.ensureAssistDisplay()
        if (display <= 0 || !validRequest(request)) return
        if (window.displayId != display) {
            val local = window.displayId == 0 || VirtualLauncher.isProjectionDisplay(window.displayId)
            if (mode == AssistantMode.GLOW && local && moveTo(window.taskId, display)) {
                scheduleMic(request, display)
            }
            return
        }
        if (mode == AssistantMode.GLOW) VirtualLauncher.holdAssistantBackground(moved = true)
        scheduleMic(request, display)
    }

    private fun scheduleMic(
        request: MicRequest,
        display: Int,
    ) {
        request.scheduled = true
        // 200 ms, then up to MIC_LOOKUPS lookups 150 ms apart while Gemini lays its bar out. A single lookup after a
        // fixed 450 ms gave up for good when the button was not there yet, and with the two dumps it took ~0.8 s from
        // the window reaching the car to the tap (ChairPlay, 2026-12-16).
        handler?.postDelayed({ tapMic(request, display, stopping = request.hotword) }, 200L)
    }

    private fun lookAgain(
        request: MicRequest,
        display: Int,
        stopping: Boolean,
    ): Boolean {
        if (!validRequest(request) || request.lookups >= MIC_LOOKUPS) return false
        request.lookups++
        handler?.postDelayed({ tapMic(request, display, stopping) }, 150L)
        return true
    }

    private fun awaitIdle(
        request: MicRequest,
        display: Int,
    ) {
        if (!validRequest(request) || request.idleChecks >= 3) return
        request.idleChecks++
        handler?.postDelayed({ tapMic(request, display, stopping = false) }, 240L)
    }

    // HOTWORD cannot consume injected PCM. Stop it once, then locate the idle button again.
    // Never reuse coordinates across layouts, tap on the phone, or toggle an existing recognition session.
    private fun tapMic(
        request: MicRequest,
        display: Int,
        stopping: Boolean,
    ) {
        if (!validRequest(request) || display != VirtualLauncher.assistDisplayId) {
            if (pendingMic === request) log("ASSIST: Gemini mic request no longer valid (display=$display)")
            return
        }
        // One shell process for both dumps (each spawn costs ~0.1 s on top of the dump itself).
        val both =
            Shell.exec(
                "dumpsys activity FloatyActivity | grep -E 'ACTIVITY |mResumed=true mStopped=false mFinished=false|" +
                    "View Hierarchy:|^ +[^ ]+\\{[0-9a-f]+ [VGI][^ ]* '; echo $DUMP_SPLIT; dumpsys window windows",
                timeoutMs = 4000L,
            )
        if (!both.ok) {
            // A hot phone (thermal 4) can run both dumps past the limit; look again instead of giving up silently.
            if (!lookAgain(request, display, stopping)) log("ASSIST: Gemini mic lookup gave up (dump exit=${both.exitCode})")
            return
        }
        val tree = both.output.substringBefore(DUMP_SPLIT)
        val button = geminiMic(tree, display)
        val window = parseAssistWindow(both.output.substringAfter(DUMP_SPLIT, ""))
        if (!window.visible || !window.googleOverlay || window.taskId != request.task || window.displayId != display) {
            if (!lookAgain(request, display, stopping)) {
                log(
                    "ASSIST: Gemini mic lookup gave up (window visible=${window.visible} google=${window.googleOverlay} " +
                        "task=${window.taskId}/${request.task} display=${window.displayId}/$display)",
                )
            }
            return
        }
        val service = CarInputClient.service ?: return
        val hotword = if (request.hotword) hotwordActive() ?: return else false
        val routes = runCatching { service.recorderRoutes() }.getOrNull() ?: return
        if (button == null && lookAgain(request, display, stopping)) return
        if (button == null || !allowGeminiTap(routes, hotword, stopping, button.listening)) {
            // Only wait for an idle layout. Never repeat the stop or tap a running recorder.
            if (!stopping && request.hotword && routes.isBlank()) awaitIdle(request, display)
            log("ASSIST: Gemini mic deferred stopping=$stopping hotword=$hotword visible=${button != null}")
            return
        }
        if (!request.hotword && runCatching { service.isAssistantListening() }.getOrNull() != false) return
        if (!validRequest(request) || display != VirtualLauncher.assistDisplayId) return
        val sent = runCatching { service.tap(display, button.x, button.y) }.getOrDefault(false)
        log("ASSIST: Gemini mic stopping=$stopping sent=$sent")
        if (!sent) return
        if (stopping) {
            awaitIdle(request, display)
        } else {
            handler?.postDelayed({
                if (pendingMic === request) {
                    val route = runCatching { service.recorderRoutes() }.getOrNull()
                    val confirmed = route?.contains("com.google.android.googlequicksearchbox source=6 device=25") == true
                    log("ASSIST: voice handoff confirmed=$confirmed")
                }
            }, 900L)
        }
    }

    private fun carMicReady() =
        CarMicController.micReady() ||
            io.github.ezn24.droidcar.aa.AndroidAutoController
                .micReady()

    private var watchState = ""

    /** Car display the overlay is currently on (-1 = not on the car). */
    @Volatile
    private var carDisplayId = -1

    /** Whether the overlay is showing on the car (TouchRouter: tapping the dock closes it). */
    fun isOnCar(): Boolean = carDisplayId >= 0

    /** Overlay is on the assistant transparent display (TouchRouter: hands all app-area touches to it). */
    fun isOnAssistLayer(): Boolean = carDisplayId >= 0 && carDisplayId == VirtualLauncher.assistDisplayId

    /** Task already moved: if it returns to the phone display, the user dismissed it on the car (see [poll]). */
    private var movedTaskId = -1

    /** Current overlay task (used to close it). */
    @Volatile
    private var currentTaskId = -1

    private val micWatch =
        object : Runnable {
            override fun run() {
                if (handler?.looper != android.os.Looper.myLooper()) return
                val svc = CarInputClient.service
                if (svc == null && handler?.looper == android.os.Looper.myLooper()) {
                    micActive = false
                    publish()
                    io.github.ezn24.droidcar.audio.MusicInterruption
                        .voice(false)
                }
                if (svc != null) {
                    val listening =
                        try {
                            svc.isAssistantListening()
                        } catch (t: Throwable) {
                            // Older UserService process lacks this method (first connect after reinstall may reuse the old process)
                            if (watchState != "unavailable") log("ASSIST: shell mic query unavailable: $t")
                            watchState = "unavailable"
                            null
                        }
                    if (handler?.looper != android.os.Looper.myLooper()) return
                    io.github.ezn24.droidcar.audio.MusicInterruption
                        .voice(listening == true)
                    if (listening == null) {
                        micActive = false
                        publish()
                    } else {
                        if (watchState != "ok") log("ASSIST: shell mic query ready (AppOps)")
                        watchState = "ok"
                        val justStarted = listening && !micActive
                        if (listening != micActive) {
                            micActive = listening
                            log("ASSIST: assistant mic active=$listening")
                        }
                        if (!listening) cancelled = false
                        if (listening && !cancelled) {
                            if (justStarted) handoffChecked = false
                            AssistantAudio.activity()
                            lastActivity = android.os.SystemClock.uptimeMillis()
                            if (justStarted) beginPolling()
                            tryHotwordHandoff()
                        }
                        publish()
                    }
                }
                // Reschedule only on this session's thread (a leftover run of an old thread after stop->start must not leak into the new
                // one)
                val h = handler ?: return
                if (h.looper == android.os.Looper.myLooper()) h.postDelayed(this, MIC_WATCH_MS)
            }
        }

    private val pollTask =
        object : Runnable {
            override fun run() {
                val owner = handler ?: return
                if (owner.looper != android.os.Looper.myLooper() || !polling) return
                poll()
                if (handler !== owner) return
                publish()
                val delay =
                    when {
                        mode == AssistantMode.GLOW && windowVisible -> 900L
                        mode == AssistantMode.GLOW && misses < 4 && requestedUntil > 0 -> 110L
                        else -> POLL_INTERVAL_MS
                    }
                if (polling) owner.postDelayed(this, delay)
            }
        }

    /** Called on session attach (VirtualLauncher); does nothing when the preference is off. */
    @Synchronized
    fun start(
        context: Context,
        logSink: (String) -> Unit,
    ) {
        stop()
        log = logSink
        val app = context.applicationContext
        mode = DisplayPrefs.assistMode(app)
        // Display off still needs assistant reply routing and music interruption.
        val t = HandlerThread("assist-overlay").apply { start() }
        val h = Handler(t.looper)
        thread = t
        handler = h
        log("ASSIST: enabled mode=$mode")
        h.post(micWatch)
        // Build the transparent display ahead of the first request: built on demand it was ready 1.8 s after the
        // hotword (ChairPlay, 2026-12-16), part of it the display itself. An empty display composes nothing; the
        // delay keeps it out of the session's start, and the on-demand path stays for when this fails.
        h.postDelayed({ if (handler === h) VirtualLauncher.ensureAssistDisplay() }, PREBUILD_MS)
    }

    /** Called on session detach: restore cards, stop the thread. */
    @Synchronized
    fun stop() {
        io.github.ezn24.droidcar.audio.MusicInterruption
            .voice(false)
        handler?.removeCallbacksAndMessages(null)
        handler = null
        thread?.quitSafely()
        thread = null
        polling = false
        requestedUntil = 0L
        lastActivity = 0L
        windowVisible = false
        micActive = false
        movedTaskId = -1
        movedTarget = -1
        currentTaskId = -1
        mode = AssistantMode.OFF
        cancelled = false
        handoffChecked = false
        pendingMic = null
        skipHandoffUntil = 0L
        VirtualLauncher.showAssistantCancel(false)
        leaveCarDisplay()
        VirtualLauncher.setAssistantPhase(AssistantPhase.IDLE)
    }

    /** Settings panel toggle: takes effect immediately during a session. */
    fun onPrefChanged(context: Context) {
        val rediscover = polling || carDisplayId >= 0
        if (VirtualLauncher.appContext() != null) {
            start(context, log)
            if (rediscover) {
                handler?.post {
                    lastActivity = android.os.SystemClock.uptimeMillis()
                    beginPolling()
                }
            }
        } else {
            stop()
        }
    }

    /**
     * User tapped somewhere the overlay cannot reach on the car (dock display): end the overlay. Returns true = handled (caller swallows
     * the tap).
     *
     * Cannot send BACK: Gemini treats BACK as "collapse" and the task jumps back to the phone display and lingers (observed with
     * misrecognized text from music pending to send). Removing the task is what truly ends it.
     */
    fun dismissFromCar(): Boolean {
        val display = carDisplayId
        val task = currentTaskId
        if (display < 0 || task < 0) return false
        Bg.run("assist-dismiss") { removeTask(task) }
        log("ASSIST: car tap on dock -> ending assistant overlay task=$task")
        return true
    }

    private fun removeTask(task: Int) {
        io.github.ezn24.droidcar.launcher.VirtualLauncher
            .removeTask(task.toString())
    }

    /** Until this uptime the window check keeps going without a mic (see [onAssistRequested]). */
    @Volatile
    private var requestedUntil = 0L

    /**
     * The car's voice key opened the assistant. The newer Gemini overlay opens as a text bar without using the mic, so the
     * mic watch never fired and the bar stayed on the desktop display under the dashboard map (2026-11-23 ChairPlay).
     */
    fun onAssistRequested() {
        val h = handler ?: return
        cancelled = false
        skipHandoffUntil = android.os.SystemClock.uptimeMillis() + 12_000L
        AssistantAudio.activity()
        if (mode == AssistantMode.OFF) return
        if (mode == AssistantMode.GLOW) VirtualLauncher.holdAssistantBackground(moved = false)
        pendingMic = MicRequest(false, android.os.SystemClock.uptimeMillis() + VOICE_KEY_MIC_MS)
        requestedUntil = android.os.SystemClock.uptimeMillis() + REQUEST_WATCH_MS
        h.post {
            if (handler !== h) return@post
            lastActivity = android.os.SystemClock.uptimeMillis()
            publish()
            beginPolling()
        }
    }

    internal fun voiceKeyDisplay(): Int {
        if (mode != AssistantMode.GLOW) return -1
        VirtualLauncher.setAssistLayerVisible(false)
        return VirtualLauncher.ensureAssistDisplay()
    }

    /**
     * Back while the assistant is up closes the assistant, whichever Back it is (knob / steering wheel through any
     * protocol, the dock or assistive dot button): before, Back went to the app behind the overlay and the assistant
     * stayed (owner, 2026-12-22). True = handled, the caller sends no Back of its own.
     */
    fun closeForBack(): Boolean {
        if (mode == AssistantMode.OFF || handler == null) return false
        val now = android.os.SystemClock.uptimeMillis()
        val up = windowVisible || micActive || requestedUntil > now || currentTaskId >= 0
        if (!up) return false
        log("ASSIST: Back -> closing the assistant")
        cancelFromCar()
        return true
    }

    fun cancelGlow(): Boolean {
        if (mode != AssistantMode.GLOW || (!polling && !micActive && requestedUntil <= android.os.SystemClock.uptimeMillis())) return false
        cancelFromCar()
        return true
    }

    fun cancelFromCar() {
        val h = handler ?: return
        cancelled = true
        pendingMic = null
        CarMicController.cancelVoiceGrace()
        requestedUntil = 0L
        skipHandoffUntil = android.os.SystemClock.uptimeMillis() + 12_000L
        VirtualLauncher.showAssistantCancel(false)
        VirtualLauncher.setAssistantPhase(AssistantPhase.IDLE)
        h.postAtFrontOfQueue {
            if (handler !== h || !cancelled) return@postAtFrontOfQueue
            polling = false
            windowVisible = false
            h.removeCallbacks(pollTask)
            val task = currentTaskId
            currentTaskId = -1
            leaveCarDisplay()
            Shell.exec("cmd voiceinteraction hide", timeoutMs = 1500L)
            // Some versions of Gemini use a standalone FloatyActivity and reject hide.
            // Revalidate the visible task before removing it. Never send a global BACK.
            val window = parseAssistWindow(Shell.exec("dumpsys window windows", timeoutMs = 2000L).output)
            if (handler === h &&
                cancelled &&
                window.visible &&
                window.taskId >= 0 &&
                (task < 0 || task == window.taskId) &&
                window.googleOverlay
            ) {
                removeTask(window.taskId)
            }
            if (!micActive) cancelled = false
        }
    }

    private fun beginPolling() {
        if (mode == AssistantMode.OFF || polling || cancelled) return
        polling = true
        misses = 0
        log("ASSIST: start checking assistant window")
        handler?.post(pollTask)
    }

    private fun poll() {
        val result = Shell.exec("dumpsys window windows", timeoutMs = 2_000L)
        if (handler?.looper != android.os.Looper.myLooper()) return
        if (cancelled) return
        val window = if (result.ok) parseAssistWindow(result.output) else AssistWindow(false)
        prepareMic(window)
        if (mode == AssistantMode.GLOW) {
            val now = android.os.SystemClock.uptimeMillis()
            if (window.visible) {
                misses = 0
                windowVisible = true
                requestedUntil = 0L
                currentTaskId = window.taskId
                // Do not show the assistant texture or take over car touches. Only move tasks
                // that landed on one of our visible displays, never an unrelated external screen.
                val id = window.displayId
                if (id > 0 && window.taskId >= 0 && VirtualLauncher.isProjectionDisplay(id)) {
                    val hidden = VirtualLauncher.ensureAssistDisplay()
                    if (hidden >= 0 && handler?.looper == android.os.Looper.myLooper()) moveTo(window.taskId, hidden)
                }
            } else if (++misses >= HIDE_AFTER_MISSES) {
                windowVisible = false
                currentTaskId = -1
                movedTaskId = -1
            }
            if (!micActive &&
                now >= requestedUntil &&
                ((!windowVisible && misses >= HIDE_AFTER_MISSES) || now - lastActivity > 20_000L)
            ) {
                windowVisible = false
                polling = false
            } else if (misses >= GIVE_UP_MISSES) {
                polling = false
            }
            return
        }
        if (window.visible) {
            misses = 0
            currentTaskId = window.taskId
            if (window.displayId == 0 && window.taskId >= 0 && window.taskId == movedTaskId) {
                // The overlay moved to the car returned to the phone display by itself: the user tapped blank space on the car to
                // collapse it.
                // After collapsing Gemini lingers on the phone (possibly with misrecognized text), so end it directly.
                log(
                    "ASSIST: assistant overlay returned from car display to phone task=${window.taskId} -> treated as closed on the car, ending it",
                )
                removeTask(window.taskId)
                leaveCarDisplay()
                return
            }
            val target = targetDisplay()
            if (target >= 0 && window.displayId != target && moveTo(window.taskId, target)) return
            if (handler?.looper == android.os.Looper.myLooper() && window.displayId != 0) showOnCarDisplay(window.displayId)
            return
        }
        misses++
        if (carDisplayId >= 0 && misses >= HIDE_AFTER_MISSES) leaveCarDisplay()
        val awaitingRequested = android.os.SystemClock.uptimeMillis() < requestedUntil
        if (carDisplayId < 0 && !micActive && !awaitingRequested && misses >= HIDE_AFTER_MISSES) {
            polling = false
            log("ASSIST: assistant window gone, stop checking")
        } else if (carDisplayId < 0 && misses >= GIVE_UP_MISSES) {
            polling = false
            log("ASSIST: mic stays active but no assistant window ($misses times), stop checking")
        }
    }

    /**
     * Where the overlay should live (settled after two rounds of user feedback on 2026-11-15):
     * - Preferred: the **assistant transparent display** (CarPlayAssist): the compositor layers it translucently over the whole app area,
     * glow fills the screen, chat bar at the bottom, map/media cards stay visible (yielding the cards made the map vanish,
     * and moving it to the map display only covered the map card; both were rejected);
     * - If the transparent display cannot be created, fall back to: dashboard/fullscreen map -> map display; otherwise -> current active
     * app display.
     */
    private fun targetDisplay(): Int {
        val assist = VirtualLauncher.ensureAssistDisplay()
        if (assist >= 0) return assist
        return if ((VirtualLauncher.dashboardMode || VirtualLauncher.mapFullscreen) && VirtualLauncher.mapDisplayId >= 0) {
            VirtualLauncher.mapDisplayId
        } else {
            VirtualLauncher.activeAppDisplayId()
        }
    }

    /** Already moved (task, target display) pairs: each combination is moved once, no repeated retries on failure or system refusal. */
    private var movedTarget = -1

    /** Move the overlay task to [target]; returns whether a move was started (no display-state handling this round). */
    private fun moveTo(
        task: Int,
        target: Int,
    ): Boolean {
        if (task < 0 || (task == movedTaskId && target == movedTarget)) return false
        movedTaskId = task
        movedTarget = target
        val r = Shell.exec("am display move-stack $task $target", timeoutMs = 3_000L)
        log("ASSIST: assistant overlay task=$task -> moved to car display $target ok=${r.ok} ${r.output.take(80)}")
        if (r.ok && mode == AssistantMode.GLOW) VirtualLauncher.holdAssistantBackground(moved = true)
        return r.ok
    }

    /** Overlay is on a car display; if it sits on a display covered by dashboard cards (fallback when a move fails), yield the cards temporarily. */
    private fun showOnCarDisplay(displayId: Int) {
        if (carDisplayId == displayId) return
        carDisplayId = displayId
        VirtualLauncher.setAssistLayerVisible(displayId == VirtualLauncher.assistDisplayId)
        val uncovered = VirtualLauncher.setAssistOnCarDisplay(displayId)
        log(
            "ASSIST: assistant overlay on car display display=$displayId -> ${if (uncovered) "yielding dashboard cards" else "not the desktop display, shown as is"}",
        )
    }

    private fun leaveCarDisplay() {
        if (carDisplayId < 0) return
        log("ASSIST: assistant overlay on the car display closed display=$carDisplayId -> restoring dashboard cards")
        carDisplayId = -1
        VirtualLauncher.setAssistLayerVisible(false)
        VirtualLauncher.setAssistOnCarDisplay(-1)
    }

    private const val MIC_WATCH_MS = 400L
    private const val MIC_LOOKUPS = 4
    private const val PREBUILD_MS = 8_000L

    // Gemini reached the car 3.7 s after the voice key on a hot phone (ChairPlay, 2026-12-16); 5 s left no time to tap.
    private const val VOICE_KEY_MIC_MS = 8_000L
    private const val DUMP_SPLIT = "===DROIDCAR-SPLIT==="

    /** How long a voice-key request waits for the assistant window to appear. */
    private const val REQUEST_WATCH_MS = 6_000L
    private const val POLL_INTERVAL_MS = 450L

    /** Consecutive misses before the window counts as closed (dumpsys occasionally drops a block, one read is not trustworthy). */
    private const val HIDE_AFTER_MISSES = 2

    /** Keeps listening but never sees an assistant window: stop checking, wait for the next mic open. */
    private const val GIVE_UP_MISSES = 20
}
