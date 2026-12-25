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

    @Volatile private var windowVisible = false
    private var lastActivity = 0L

    @Volatile private var cancelled = false

    @Volatile private var skipHandoffUntil = 0L
    private var handoffChecked = false

    private fun publish() {
        val now = android.os.SystemClock.uptimeMillis()
        val listening = called(now)
        val phase =
            if (cancelled) {
                AssistantPhase.IDLE
            } else {
                assistantPhase(now < maxOf(requestedUntil, reopeningUntil), listening, windowVisible)
            }
        if (mode == AssistantMode.GLOW) VirtualLauncher.setAssistantPhase(phase)
        // The car hears of it too (CarPlay modesChanged speech): listening = recognising, the reply = speaking
        val speech =
            when (phase) {
                AssistantPhase.LISTENING -> 2L
                // A visible window is not speech (it shows before listening starts): only a reply actually heard is
                AssistantPhase.ACTIVE -> if (AssistantAudio.speakingRecently()) 1L else -1L
                else -> -1L
            }
        io.github.ezn24.droidcar.SessionController.currentClient
            ?.setPhoneSpeech(speech)
        showNote(now, listening)
        VirtualLauncher.showAssistantCancel(!cancelled && (isOnCar() || (mode == AssistantMode.GLOW && phase != AssistantPhase.IDLE)))
    }

    /** This question was started by a hotword, on the phone's own microphone. */
    private var onPhoneMic = false
    private val turn = AssistantTurn()

    /**
     * The system is in its assistant conversation mode, which Gemini sets 0.13 to 0.3 s after a real "OK Google" and never
     * for a rejected one (S24, Android 17, 2026-12-25): known at once, where the window took over a second. Phones
     * without that mode go by the window and the time.
     */
    @Volatile private var conversation = false
    private var modeListener: android.media.AudioManager.OnModeChangedListener? = null
    private var audio: android.media.AudioManager? = null

    private fun watchMode(
        context: Context,
        h: Handler,
    ) {
        val wanted =
            runCatching { android.media.AudioManager::class.java.getField("MODE_ASSISTANT_CONVERSATION").getInt(null) }
                .getOrDefault(MODE_ASSISTANT_CONVERSATION)
        val manager = context.getSystemService(android.media.AudioManager::class.java) ?: return
        val listener =
            android.media.AudioManager.OnModeChangedListener { mode ->
                if (handler !== h) return@OnModeChangedListener
                val on = mode == wanted
                if (on == conversation) return@OnModeChangedListener
                conversation = on
                conversationKnown = true
                log("ASSIST: conversation mode=$on")
                if (on) checkInternet(context, h)
                h.removeCallbacks(micWatch)
                h.post(micWatch)
            }
        runCatching { manager.addOnModeChangedListener({ h.post(it) }, listener) }
            .onSuccess {
                audio = manager
                modeListener = listener
            }.onFailure { log("ASSIST: conversation mode cannot be watched: $it") }
    }

    /** This phone has told of a conversation before, so its end can be believed. */
    private var conversationKnown = false

    @Volatile private var offline = false

    /**
     * Gemini works on Google's servers, and the phone goes on trusting a hotspot whose internet has just gone: in the
     * owner's test of 2026-12-25 both questions asked in such a gap (18 to 20 s each, five in four minutes) got no answer
     * and both asked outside one did. Told by an icon, as Gemini only chimes.
     */
    private fun checkInternet(
        context: Context,
        h: Handler,
    ) {
        Bg.run("assist-internet") {
            // The default network, as Gemini uses it: this process is bound to the car's hotspot
            val network = context.getSystemService(android.net.ConnectivityManager::class.java)?.activeNetwork
            val reached =
                runCatching {
                    val c = network!!.openConnection(java.net.URL(INTERNET_CHECK)) as java.net.HttpURLConnection
                    c.connectTimeout = INTERNET_CHECK_MS
                    c.readTimeout = INTERNET_CHECK_MS
                    c.useCaches = false
                    try {
                        c.responseCode
                    } finally {
                        c.disconnect()
                    }
                }.isSuccess
            h.post {
                if (handler !== h || offline == !reached) return@post
                offline = !reached
                log("ASSIST: internet ${if (reached) "reached" else "not reached, Gemini cannot answer"}")
                publish()
            }
        }
    }

    private fun unwatchMode() {
        offline = false
        modeListener?.let { l -> runCatching { audio?.removeOnModeChangedListener(l) } }
        modeListener = null
        audio = null
        conversation = false
    }

    /** When the microphone went on, and whether the assistant's window was seen since. */
    private var micSince = 0L
    private var windowSeen = false

    /**
     * The assistant really listens. The phone checks everything that sounds like "OK Google" for about a second with the
     * same microphone use and mostly drops it: glow, icon and music pause came up although nobody had called (owner,
     * 2026-12-25; 0.9 to 1.4 s on the S24, without a window).
     */
    private fun called(now: Long) = micActive && (conversation || windowSeen || ownRequest(now) || now - micSince >= HOTWORD_CHECK_MS)

    /** The car's voice key (or the reopening after a hotword) asked for this microphone. */
    private fun ownRequest(now: Long) = pendingMic?.let { !it.hotword && now < it.deadline } == true

    private var shownNote = AssistantNote.NONE

    /** Glow mode only: the native window says it itself. */
    private fun showNote(
        now: Long,
        listening: Boolean,
    ) {
        val request = pendingMic?.takeIf { now < it.deadline && !it.served && !it.hotword }
        if (request != null && micActive) request.served = true
        val switching = request != null && !request.served && request.tappedAt == 0L
        // Between our tap and the microphone's start
        val starting =
            !micActive && request != null && !request.served && request.tappedAt > 0L && now - request.tappedAt < TAP_TO_LISTEN_MS
        // "OK Google" with a car microphone: what is said before it is opened again there is lost
        // (or not checked yet: that takes a shell command of up to a second, and the wait icon has to come first)
        val unchecked = micActive && !handoffChecked && now >= skipHandoffUntil
        val toReopen = (unchecked || pendingMic?.let { it.hotword && now < it.deadline } == true) && carMicAvailable()
        val opening = !micActive && !windowVisible && now < requestedUntil
        val note =
            if (mode != AssistantMode.GLOW || cancelled) {
                turn.reset()
                AssistantNote.NONE
            } else {
                turn.next(
                    AssistantTurn.Signals(
                        preparing = switching || starting || opening || now < reopeningUntil || (listening && toReopen),
                        listening = listening,
                        // While the conversation goes on, sound after listening is the reply; the chime that ends one
                        // without an answer comes just after it is closed
                        replying = AssistantAudio.talkingRecently() || (conversation && AssistantAudio.soundingRecently()),
                        over = conversationKnown && !conversation,
                        offline = offline,
                        micAt = if (onPhoneMic) 0L else VoiceLevel.micAt,
                        voiceAt = if (onPhoneMic) 0L else VoiceLevel.voiceAt,
                    ),
                    now,
                )
            }
        if (note == shownNote) return
        shownNote = note
        log("ASSIST: note $note")
        VirtualLauncher.showAssistantNote(note)
    }

    private class MicRequest(
        val hotword: Boolean,
        val deadline: Long,
    ) {
        var lookups = 0
        var scheduled = false
        var task = -1

        /** Voice key: when the button was pressed to start listening on the car's microphone. */
        @Volatile var tappedAt = 0L

        /** The microphone it asked for is on. */
        var served = false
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
        if (io.github.ezn24.droidcar.call.CallState.current != null) return
        handoffChecked = true
        val hotword =
            hotwordActive() ?: hotwordOnlyRecording(runCatching { CarInputClient.service?.recorderRoutes() }.getOrNull())
        if (hotword != true) log("ASSIST: left where it opened, not a hotword (check=$hotword)")
        if (hotword != true || cancelled || handler?.looper != android.os.Looper.myLooper()) return
        if (runCatching { CarInputClient.service?.isAssistantListening() }.getOrNull() != true) return
        skipHandoffUntil = now + 6000L
        // See [prepareMic]: opened again on the car's microphone, or left alone on the phone's
        onPhoneMic = true
        pendingMic = MicRequest(true, now + HOTWORD_WINDOW_MS)
        beginPolling()
    }

    private fun validRequest(request: MicRequest) =
        pendingMic === request &&
            !cancelled &&
            handler?.looper == android.os.Looper.myLooper() &&
            android.os.SystemClock.uptimeMillis() < request.deadline &&
            io.github.ezn24.droidcar.call.CallState.current == null

    private fun prepareMic(window: AssistWindow) {
        val request = pendingMic ?: return
        if (request.scheduled || !window.visible || !window.googleOverlay || window.taskId < 0 || !validRequest(request)) return
        if (request.task >= 0 && request.task != window.taskId) return
        request.task = window.taskId
        if (request.hotword) {
            if (carMicAvailable()) {
                pendingMic = null
                reopenOnCarMic(window.taskId)
                return
            }
            // Nothing of ours touches it while it listens; its window moves to the car afterwards
            if (micActive && window.displayId == 0) return
        }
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

    private fun carMicAvailable() =
        CarMicController.available() ||
            io.github.ezn24.droidcar.aa.AndroidAutoController
                .micReady()

    /** Until this uptime the hotword's question is being opened again: talking now would be lost. */
    @Volatile private var reopeningUntil = 0L

    /**
     * "OK Google" listens on the phone's microphone and cannot be given the car's. Pressing its button to stop and again
     * to start failed 4 times of 8 (the button was gone), while the car's voice key reached the car's microphone 7 times
     * of 7 (S24 + ChairPlay, 2026-12-24 / 25). So the hotword's window is closed and the assistant opened as by that key.
     */
    private fun reopenOnCarMic(task: Int) {
        val h = handler ?: return
        log("ASSIST: hotword question -> opening the assistant again on the car's microphone")
        reopeningUntil = android.os.SystemClock.uptimeMillis() + REOPEN_MS
        // Not our own reopening taken for the next hotword
        handoffChecked = true
        publish()
        Bg.run("assist-reopen") {
            removeTask(task)
            val giveUpAt = android.os.SystemClock.uptimeMillis() + 1_200L
            while (android.os.SystemClock.uptimeMillis() < giveUpAt &&
                runCatching { CarInputClient.service?.isAssistantListening() }.getOrNull() == true
            ) {
                Thread.sleep(60)
            }
            if (handler === h && !cancelled) CarMicController.summonAssistant()
            reopeningUntil = 0L
        }
    }

    private fun scheduleMic(
        request: MicRequest,
        display: Int,
    ) {
        request.scheduled = true
        if (request.hotword) {
            log("ASSIST: hotword question goes on, only its window is on the car")
            return
        }
        // 200 ms, then up to MIC_LOOKUPS lookups 150 ms apart while Gemini lays its bar out. A single lookup after a
        // fixed 450 ms gave up for good when the button was not there yet, and with the two dumps it took ~0.8 s from
        // the window reaching the car to the tap (ChairPlay, 2026-12-16).
        handler?.postDelayed({ tapMic(request, display) }, 200L)
    }

    private fun lookAgain(
        request: MicRequest,
        display: Int,
    ): Boolean {
        if (!validRequest(request) || request.lookups >= MIC_LOOKUPS) return false
        request.lookups++
        handler?.postDelayed({ tapMic(request, display) }, 150L)
        return true
    }

    // Never reuse coordinates across layouts, tap on the phone, or toggle an existing recognition session.
    private fun tapMic(
        request: MicRequest,
        display: Int,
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
            if (!lookAgain(request, display)) log("ASSIST: Gemini mic lookup gave up (dump exit=${both.exitCode})")
            return
        }
        val tree = both.output.substringBefore(DUMP_SPLIT)
        val button = geminiMic(tree, display)
        val window = parseAssistWindow(both.output.substringAfter(DUMP_SPLIT, ""))
        if (!window.visible || !window.googleOverlay || window.taskId != request.task || window.displayId != display) {
            if (!lookAgain(request, display)) {
                log(
                    "ASSIST: Gemini mic lookup gave up (window visible=${window.visible} google=${window.googleOverlay} " +
                        "task=${window.taskId}/${request.task} display=${window.displayId}/$display)",
                )
            }
            return
        }
        val service = CarInputClient.service ?: return
        val routes = runCatching { service.recorderRoutes() }.getOrNull() ?: return
        if (button == null && lookAgain(request, display)) return
        if (button == null || !allowGeminiTap(routes, button.listening)) {
            log("ASSIST: Gemini mic deferred visible=${button != null}")
            return
        }
        if (runCatching { service.isAssistantListening() }.getOrNull() != false) return
        if (!validRequest(request) || display != VirtualLauncher.assistDisplayId) return
        val sent = runCatching { service.tap(display, button.x, button.y) }.getOrDefault(false)
        log("ASSIST: Gemini mic sent=$sent")
        if (!sent) return
        request.tappedAt = android.os.SystemClock.uptimeMillis()
        handler?.postDelayed({
            if (pendingMic === request) {
                val route = runCatching { service.recorderRoutes() }.getOrNull()
                val confirmed = route?.contains("com.google.android.googlequicksearchbox source=6 device=25") == true
                log("ASSIST: voice handoff confirmed=$confirmed")
            }
        }, 900L)
    }

    private var watchState = ""

    /** Car display the overlay is currently on (-1 = not on the car). */
    @Volatile
    private var carDisplayId = -1

    /** Whether the overlay is showing on the car (TouchRouter: tapping the dock closes it). */
    fun isOnCar(): Boolean = carDisplayId >= 0

    /** Overlay is on the assistant transparent display (TouchRouter: hands all app-area touches to it). */
    fun isOnAssistLayer(): Boolean = carDisplayId >= 0 && carDisplayId == VirtualLauncher.assistDisplayId

    /** Task already moved: if it returns to the phone display, the user dismissed it on the car (see [poll]). */
    private val moves = OverlayMoves()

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
                    if (listening == null) {
                        micActive = false
                        publish()
                    } else {
                        if (watchState != "ok") log("ASSIST: shell mic query ready (AppOps)")
                        watchState = "ok"
                        val justStarted = listening && !micActive
                        if (listening != micActive) {
                            micActive = listening
                            micSince = android.os.SystemClock.uptimeMillis()
                            windowSeen = false
                            log("ASSIST: assistant mic active=$listening")
                        }
                        if (!listening) cancelled = false
                        if (listening && !cancelled) {
                            if (justStarted) {
                                // Our own start is dictation: checking it later turned the icon grey in mid-sentence
                                handoffChecked = ownRequest(micSince)
                                onPhoneMic = false
                                moves.newRequest(shownOnCar = carDisplayId >= 0)
                            }
                            AssistantAudio.activity()
                            lastActivity = android.os.SystemClock.uptimeMillis()
                            if (justStarted) beginPolling()
                            publish()
                            tryHotwordHandoff()
                        }
                        publish()
                    }
                    io.github.ezn24.droidcar.audio.MusicInterruption
                        .voice(called(android.os.SystemClock.uptimeMillis()))
                }
                // Reschedule only on this session's thread (a leftover run of an old thread after stop->start must not leak into the new
                // one)
                val h = handler ?: return
                if (h.looper ==
                    android.os.Looper.myLooper()
                ) {
                    h.postDelayed(this, if (conversation && !micActive) MIC_START_MS else MIC_WATCH_MS)
                }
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
                        // A real call waits for its window to be opened again on the car's microphone
                        conversation && pendingMic?.hotword == true -> 110L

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
        watchMode(app, h)
        AssistantAudio.onSound = { h.post { if (handler === h) publish() } }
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
        unwatchMode()
        AssistantAudio.onSound = null
        handler?.removeCallbacksAndMessages(null)
        handler = null
        thread?.quitSafely()
        thread = null
        polling = false
        requestedUntil = 0L
        lastActivity = 0L
        windowVisible = false
        micActive = false
        moves.forget()
        currentTaskId = -1
        mode = AssistantMode.OFF
        cancelled = false
        handoffChecked = false
        pendingMic = null
        skipHandoffUntil = 0L
        VirtualLauncher.showAssistantCancel(false)
        clearNote()
        leaveCarDisplay()
        VirtualLauncher.setAssistantPhase(AssistantPhase.IDLE)
    }

    private fun clearNote() {
        reopeningUntil = 0L
        shownNote = AssistantNote.NONE
        VirtualLauncher.showAssistantNote(AssistantNote.NONE)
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
        // Its own start is no hotword; one said soon after is
        skipHandoffUntil = android.os.SystemClock.uptimeMillis() + 5_000L
        AssistantAudio.activity()
        if (mode == AssistantMode.OFF) return
        if (mode == AssistantMode.GLOW) VirtualLauncher.holdAssistantBackground(moved = false)
        pendingMic = MicRequest(false, android.os.SystemClock.uptimeMillis() + VOICE_KEY_MIC_MS)
        requestedUntil = android.os.SystemClock.uptimeMillis() + REQUEST_WATCH_MS
        h.post {
            if (handler !== h) return@post
            lastActivity = android.os.SystemClock.uptimeMillis()
            moves.newRequest(shownOnCar = carDisplayId >= 0)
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
        clearNote()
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
        if (window.visible) windowSeen = true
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
                moves.forget()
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
            if (window.displayId == 0 && window.taskId >= 0 && window.taskId == moves.task) {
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

    /** Move the overlay task to [target]; returns whether a move was started (no display-state handling this round). */
    private fun moveTo(
        task: Int,
        target: Int,
    ): Boolean {
        if (!moves.claim(task, target)) return false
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

    /** The conversation has begun and its microphone comes on any moment. */
    private const val MIC_START_MS = 100L

    /** `AudioManager.MODE_ASSISTANT_CONVERSATION`, newer than the SDK this is built with. */
    private const val MODE_ASSISTANT_CONVERSATION = 7
    private const val INTERNET_CHECK = "https://www.google.com/generate_204"
    private const val INTERNET_CHECK_MS = 2_000
    private const val HOTWORD_CHECK_MS = 1_800L
    private const val REOPEN_MS = 5_000L
    private const val TAP_TO_LISTEN_MS = 1_500L

    /** A hotword question (up to 10 s of listening, then the answer) whose window still has to move. */
    private const val HOTWORD_WINDOW_MS = 30_000L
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
