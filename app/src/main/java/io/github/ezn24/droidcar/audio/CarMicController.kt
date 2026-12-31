package io.github.ezn24.droidcar.audio

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import io.github.ezn24.droidcar.SessionController
import io.github.ezn24.droidcar.airplay.AirPlayClient
import io.github.ezn24.droidcar.airplay.CarMic
import io.github.ezn24.droidcar.net.CarNetwork
import io.github.ezn24.droidcar.shizuku.CarInputClient
import io.github.ezn24.droidcar.shizuku.Shell
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Head-unit microphone uplink (2026-11-17, docs/MIC-RESEARCH.md).
 *
 * **Automatic switching**: during a session, every [WATCH_INTERVAL_MS] check who is recording (AppOps RECORD_AUDIO).
 * When another app records (recorder, call, Gemini voice input) open the car mic stream + Shizuku recording injection,
 * and tear it down [QUIET_STOP_MS] after recording stops. Tests show the injection is registered only once recording
 * starts, and the switch happens within 1s.
 *
 * A map app that records does not count: Amap probably opens the microphone for its wake word with navigation, which needs
 * no car microphone. A car that answers the microphone SETUP with an error is not asked again by this app version: the VW
 * Tiguan L of issue #2 answered 400 and closed the whole session in the same moment (2026-12-08).
 *
 * **Head-unit voice button** (`requestSiri`): open the car mic first, then summon the assistant (`cmd voiceinteraction show`).
 *
 * While injecting, the phone's own microphone is dead for all apps, so the injection exists only while someone records.
 * The "Hey Google" hotword and the conversation after it use the HOTWORD/DSP path, which injection cannot reach.
 */
object CarMicController {
    private class Active(
        val client: AirPlayClient,
        val info: AirPlayClient.MicStreamInfo,
        val socket: DatagramSocket,
        @Volatile var output: ParcelFileDescriptor.AutoCloseOutputStream,
        val startedAt: Long,
        /**
         * Do not wind down for "nobody recording" before this time (the voice button just summoned the assistant, which
         * has not opened the mic yet).
         */
        @Volatile var graceUntil: Long,
        val reason: String,
        /** Carries a phone (PSTN) call: the microphone goes into the call itself, not into recording apps. */
        val phoneCall: Boolean = false,
        /** Runs once the stream has ended, see [Binding.mediaStream]. */
        val afterwards: (() -> Unit)? = null,
    ) {
        @Volatile var lastPcmAt = 0L

        /** When the running write into [output] began, 0 = none: a phone call's uplink can stop taking audio. */
        @Volatile var writingSince = 0L

        @Volatile var reopens = 0

        @Volatile var reopenedAt = 0L

        @Volatile var lastDownlinkAt = 0L

        @Volatile var packets = 0

        @Volatile var badPackets = 0

        @Volatile var sent = 0

        /** Far-end call voice while a call is connected (fed into this stream's downlink instead of silence). */
        @Volatile var callAudio: CallAudio? = null

        @Volatile var callFrames = 0
    }

    /** Shell-side capture of the call's far-end voice, buffered for the 20ms downlink tick (at most [MAX_CALL_BUFFER_MS]). */
    private class CallAudio(
        val pipe: ParcelFileDescriptor,
        sampleRate: Int,
    ) {
        private val buffer = ByteArray(sampleRate * 2 * MAX_CALL_BUFFER_MS / 1000)
        private var start = 0
        private var size = 0

        /** Last audio from the service; silence counts, a stalled capture delivers nothing. */
        @Volatile var lastAt = SystemClock.uptimeMillis()

        @Volatile var dropped = 0

        @Synchronized
        fun put(
            src: ByteArray,
            length: Int,
        ) {
            lastAt = SystemClock.uptimeMillis()
            for (i in 0 until length) {
                if (size == buffer.size) {
                    // Keep the newest audio: a call must not drift behind
                    start = (start + 1) % buffer.size
                    size--
                    dropped++
                }
                buffer[(start + size) % buffer.size] = src[i]
                size++
            }
        }

        /** Fills [out] with the next frame as big-endian PCM (wire order); false while not enough audio is buffered. */
        @Synchronized
        fun takeBigEndian(out: ByteArray): Boolean {
            if (size < out.size) return false
            var i = 0
            while (i + 1 < out.size) {
                // Android captures s16le, the car stream is s16be
                out[i + 1] = buffer[start]
                out[i] = buffer[(start + 1) % buffer.size]
                start = (start + 2) % buffer.size
                size -= 2
                i += 2
            }
            return true
        }
    }

    private class Binding(
        val client: AirPlayClient,
        val sharedSecret: ByteArray,
        val ownPackage: String,
        val mediaStreamType: () -> Long?,
        /** Ends the media stream with the car (false) and sets it up again (true), see [HeadUnitProfile.endsMediaForVoice]. */
        val mediaStream: (Boolean) -> Unit,
    )

    @Volatile
    private var active: Active? = null

    @Volatile
    private var binding: Binding? = null

    @Volatile
    private var watcher: Thread? = null

    @Volatile
    private var lastPressAt = 0L

    /** A phone call whose audio could not be moved to the car stays on the phone until it ends. */
    @Volatile
    private var phoneCallFailed = false

    private val lock = Any()

    private fun log(line: String) = SessionController.appendLog(line)

    /** Called once the session is up (event channel ready): starts the recording watch for automatic switching. */
    fun attach(
        client: AirPlayClient,
        sharedSecret: ByteArray?,
        ownPackage: String,
        mediaStreamType: () -> Long?,
        mediaStream: (Boolean) -> Unit = {},
    ) {
        detach("new session")
        if (sharedSecret == null) {
            log("CARMIC: plaintext session has no shared key, car microphone unavailable")
            return
        }
        val format = client.carMicFormat() ?: client.carMicFormat(call = true)
        if (format == null) {
            log("CARMIC: car /info has no compatible mono voice format - car microphone unavailable")
            return
        }
        if (refusedBefore()) {
            log("CARMIC: this car refused its microphone stream before - calls and the assistant use the phone microphone")
            // The watch keeps running: the call card needs it
        } else {
            log("CARMIC: car microphone available (${format.sampleRate}Hz mono), switches automatically when an app records")
        }
        val bound = Binding(client, sharedSecret, ownPackage, mediaStreamType, mediaStream)
        binding = bound
        watcher =
            Thread({ watchLoop(bound) }, "car-mic-watch").apply {
                isDaemon = true
                start()
            }
    }

    /** Session end: stop the watch + wind down (any thread, idempotent). */
    fun detach(reason: String) {
        binding = null
        watcher?.interrupt()
        watcher = null
        stop(reason)
    }

    /** Head-unit voice button (background thread). Pressing again while the assistant is listening = end. */
    fun onVoiceButton() {
        val now = SystemClock.uptimeMillis()
        if (now - lastPressAt < PRESS_DEBOUNCE_MS) return
        lastPressAt = now
        val overlay = io.github.ezn24.droidcar.assist.AssistOverlayController
        val cancelled = overlay.cancelGlow()
        if (cancelled) return
        if (active?.phoneCall == true) {
            log("CARMIC: voice button ignored during a phone call")
            return
        }
        if (active != null) {
            stop("voice button pressed again")
            Shell.exec("cmd voiceinteraction hide", timeoutMs = 3_000L)
            return
        }
        summonAssistant()
    }

    /** The car offers a microphone the assistant can be given (CarPlay; it is opened when needed). */
    fun available(): Boolean = binding?.let { !it.client.micStreamRefused && !refusedBefore() && it.client.carMicFormat() != null } == true

    /** Opens the assistant on the car's microphone, on its hidden display where there is one. Background thread. */
    fun summonAssistant() {
        val overlay = io.github.ezn24.droidcar.assist.AssistOverlayController
        val bound = binding
        val started = bound != null && start(bound, "voice button", graceMs = VOICE_BUTTON_GRACE_MS)
        if (!started) log("CARMIC: car microphone unavailable - summoning the assistant anyway (using the phone microphone)")
        val display = overlay.voiceKeyDisplay()
        overlay.onAssistRequested()
        if (display > 0) {
            val key = Shell.exec("input -d $display keyevent KEYCODE_ASSIST", timeoutMs = 3000L)
            log("CARMIC: assist key on hidden display=$display ok=${key.ok}")
            if (key.ok) return
        }
        val shown = Shell.exec("cmd voiceinteraction show", timeoutMs = 3_000L)
        log("CARMIC: assistant summoned ok=${shown.ok}${if (shown.ok) "" else " (${shown.output.take(80)})"}")
        if (!shown.ok) {
            // Android 17 on the S24 refuses `cmd voiceinteraction show` to shell (SecurityException, 2026-11-23).
            // The assist key goes through the system's own assist path, the same as a long press on Home.
            val key = Shell.exec("input keyevent KEYCODE_ASSIST", timeoutMs = 3_000L)
            log("CARMIC: assistant via assist key ok=${key.ok}")
        }
    }

    private fun refusalPrefs() = SessionController.appContext?.getSharedPreferences("car_mic", android.content.Context.MODE_PRIVATE)

    private fun refusalKey(): String? =
        SessionController.appContext?.let {
            io.github.ezn24.droidcar.cars.KnownCars
                .selectedCar(it)
                ?.key
        }

    /** A voice or call stream is up in the car. */
    internal fun streamUp(): Boolean = active != null

    internal fun refusedBefore(): Boolean {
        val key = refusalKey() ?: return false
        return refusalPrefs()?.getInt(key, 0) == io.github.ezn24.droidcar.BuildConfig.VERSION_CODE
    }

    private fun rememberRefusal() {
        val key = refusalKey() ?: return
        refusalPrefs()?.edit()?.putInt(key, io.github.ezn24.droidcar.BuildConfig.VERSION_CODE)?.apply()
        log("CARMIC: the car refused the microphone stream - not asking this car again")
    }

    private fun foreignRecorders(bound: Binding): List<String> =
        io.github.ezn24.droidcar.call.CallWatch
            .recorders(bound.ownPackage)

    private fun activeCall() =
        io.github.ezn24.droidcar.call.CallState.current
            ?.phase == io.github.ezn24.droidcar.call.CallState.Phase.ACTIVE

    private fun watchLoop(bound: Binding) {
        var quietSince = 0L
        var logged = ""
        var retryAfter = 0L
        try {
            while (binding === bound) {
                Thread.sleep(WATCH_INTERVAL_MS)
                val recorders = foreignRecorders(bound)
                io.github.ezn24.droidcar.call.CallWatch
                    .poll(recorders, bound.ownPackage)
                val now = SystemClock.uptimeMillis()
                val current = active
                val google = io.github.ezn24.droidcar.assist.GOOGLE_APP
                val hotword =
                    google in recorders &&
                        current == null &&
                        io.github.ezn24.droidcar.assist.hotwordOnlyRecording(
                            runCatching { CarInputClient.service?.recorderRoutes() }.getOrNull(),
                        )
                val wanting =
                    recorders.filterNot {
                        io.github.ezn24.droidcar.launcher.VirtualLauncher
                            .isMapPackage(it) ||
                            (hotword && it == google)
                    }
                if (recorders.joinToString() != logged) {
                    logged = recorders.joinToString()
                    if (recorders.isNotEmpty()) {
                        log(
                            "CARMIC: recording: $logged${if (wanting.isEmpty()) " (${if (hotword) "OK Google" else "map app"}, stays on the phone microphone)" else ""}",
                        )
                    }
                }
                val phoneCall =
                    io.github.ezn24.droidcar.call.CallState
                        .phoneCallActive()
                if (!phoneCall) phoneCallFailed = false
                if (current != null && current.phoneCall != phoneCall && !(phoneCall && phoneCallFailed)) {
                    stop(if (phoneCall) "switching to the phone call" else "phone call ended", current)
                    continue
                }
                if (phoneCall) {
                    quietSince = 0L
                    if (current == null && !phoneCallFailed && !start(bound, "phone call", graceMs = 0L, phoneCall = true)) {
                        phoneCallFailed = true
                        log("CARMIC: phone call audio stays on the phone")
                    }
                    continue
                }
                val call = activeCall() && bound.client.carMicFormat(call = true)?.audioType == CarMic.TELEPHONY
                if (current != null && call && current.info.format.audioType != CarMic.TELEPHONY) {
                    stop("switching to telephony", current)
                    continue
                }
                if (current != null && current.info.format.audioType == CarMic.TELEPHONY && !call) {
                    stop("call ended", current)
                    continue
                }
                if (wanting.isNotEmpty() || call) {
                    quietSince = 0L
                    if (current == null && now >= retryAfter) {
                        if (!start(bound, "recording: ${wanting.joinToString()}", graceMs = 0L)) {
                            // On failure do not retry every 400ms (floods the log and re-registers the policy): back off, then retry
                            retryAfter = now + RETRY_BACKOFF_MS
                            if (!bound.client.micStreamRefused && !refusedBefore()) {
                                log("CARMIC: start failed, retrying in ${RETRY_BACKOFF_MS / 1000}s")
                            }
                        }
                    }
                } else if (current != null) {
                    if (quietSince == 0L) quietSince = now
                    when {
                        now < current.graceUntil -> Unit
                        // As Siri does: the answer is heard on the stream the question went over, at the car's voice volume
                        AssistantAudio.replyPending() -> Unit
                        now - quietSince >= QUIET_STOP_MS -> stop("no app recording any more")
                    }
                } else {
                    quietSince = 0L
                }
                if (current != null && now - current.startedAt >= MAX_SESSION_MS) stop("max duration exceeded")
            }
        } catch (_: InterruptedException) {
        }
    }

    private fun start(
        bound: Binding,
        reason: String,
        graceMs: Long,
        phoneCall: Boolean = false,
    ): Boolean {
        synchronized(lock) { if (active != null) return true }
        val client = bound.client
        if (client.micStreamRefused || refusedBefore()) return false
        val format = client.carMicFormat(call = activeCall()) ?: return false
        val service =
            CarInputClient.service ?: run {
                log("CARMIC: Shizuku service unavailable, cannot inject microphone")
                return false
            }
        val socket =
            runCatching {
                DatagramSocket(0).apply {
                    soTimeout = SOCKET_TIMEOUT_MS
                    CarNetwork.bind(this, "mic UDP")
                }
            }.getOrElse {
                log("CARMIC: cannot open UDP port: ${it.message}")
                return false
            }
        val pipe =
            runCatching {
                if (phoneCall) service.startPhoneCallUplink(format.sampleRate) else service.startMicInjection(format.sampleRate)
            }.getOrNull() ?: run {
                log("CARMIC: microphone injection failed to start (see /data/local/tmp/carinput_svc.log)")
                if (phoneCall) logService()
                socket.close()
                return false
            }
        CarPlayGuidance.yieldMainAudio()
        val mediaEnds = client.endsMediaForVoice()
        if (mediaEnds) {
            bound.mediaStream(false)
            if (!phoneCall) client.declareSpeechNow(SPEECH_ACTIVE)
        }
        val info = client.runMicStream(bound.sharedSecret, format, socket.localPort)
        if (info == null) {
            if (mediaEnds) mediaBack(bound, client)
            if (client.micStreamRefused) rememberRefusal()
            runCatching { pipe.close() }
            runCatching { service.stopMicInjection() }
            socket.close()
            return false
        }
        // Same as media audio: a stream added after RECORD needs another RECORD to join the session
        client.record()
        if (bound.mediaStreamType() == CarMic.STREAM_TYPE_MAIN_AUDIO) {
            log(
                "CARMIC: note media audio is also type=100 - some head units' TEARDOWN looks only at type, " +
                    "so ending may also tear down the media stream",
            )
        }
        val now = SystemClock.uptimeMillis()
        val session =
            Active(
                client = client,
                info = info,
                socket = socket,
                output = ParcelFileDescriptor.AutoCloseOutputStream(pipe),
                startedAt = now,
                graceUntil = now + graceMs,
                reason = reason,
                phoneCall = phoneCall,
                afterwards = if (mediaEnds) ({ mediaBack(bound, client) }) else null,
            )
        synchronized(lock) { active = session }
        log("CARMIC: opening car microphone ($reason)")
        val firstPacket = CountDownLatch(1)
        Thread({ receiveLoop(session, firstPacket) }, "car-mic-rx").apply {
            isDaemon = true
            start()
        }
        val host = client.activeHost?.let { runCatching { InetAddress.getByName(it) }.getOrNull() }
        if (info.carDataPort > 0 && host != null) {
            Thread({ downlinkLoop(session, host) }, "car-mic-tx").apply {
                isDaemon = true
                start()
            }
        } else {
            log(
                "CARMIC: car gave no downlink port (dataPort=${info.carDataPort} host=${client.activeHost}) - " +
                    "not sending silence keepalive",
            )
        }
        val arrived =
            try {
                firstPacket.await(FIRST_PACKET_WAIT_MS, TimeUnit.MILLISECONDS) && session.packets > 0
            } catch (_: InterruptedException) {
                stop("microphone startup cancelled", session)
                Thread.currentThread().interrupt()
                return false
            }
        if (phoneCall && !arrived) {
            // The call's microphone is replaced by now: without the car's the other side would hear nothing
            stop("the car sent no microphone audio for the phone call", session)
            return false
        }
        if (format.opus && !arrived) {
            stop("no decoded Opus audio", session)
            return false
        }
        if (active !== session) return false
        if (info.carDataPort > 0 && host != null) {
            Thread({ callAudioLoop(session) }, "car-call-audio").apply {
                isDaemon = true
                start()
            }
        }
        log(
            if (arrived) {
                "CARMIC: OK car microphone arrived (${SystemClock.uptimeMillis() - session.startedAt}ms) - injecting"
            } else {
                "CARMIC: no car microphone packet within ${FIRST_PACKET_WAIT_MS}ms - keeping injection and waiting"
            },
        )
        return true
    }

    /**
     * Downlink silence: one packet every 20ms. The receiver (confirmed on WinPlay) opens the mic only on the first downlink
     * packet of this stream; a real iPhone also sends sound on it when Siri/a call starts.
     */
    internal fun voiceDownlinkReady(): Boolean {
        val session = active ?: return false
        return session.callAudio == null && SystemClock.uptimeMillis() - session.lastDownlinkAt < 150
    }

    internal fun cancelVoiceGrace() {
        active?.takeIf { it.reason == "voice button" }?.graceUntil = 0L
    }

    internal fun micReady() = active?.let { SystemClock.uptimeMillis() - it.lastPcmAt < 400 } == true

    private fun downlinkLoop(
        session: Active,
        host: InetAddress,
    ) {
        val samples = session.info.format.sampleRate / 50
        val silence = ByteArray(samples * 2)
        val voice = ByteArray(samples * 2)
        var sequence = 0
        var timestamp = 0L
        var counter = 0L
        var next = SystemClock.uptimeMillis()
        var encoder: VoiceOpus? = null
        try {
            if (session.info.format.opus) encoder = VoiceOpus(true)
            while (active === session) {
                val frame =
                    if (session.callAudio?.takeBigEndian(voice) == true) {
                        session.callFrames++
                        voice
                    } else if (session.callAudio == null && AssistantAudio.takeVoice(voice, session.info.format.sampleRate)) {
                        voice
                    } else {
                        silence
                    }
                val payload = if (encoder == null) frame else encoder.process(frame)
                if (payload == null) {
                    next += 20
                    Thread.sleep((next - SystemClock.uptimeMillis()).coerceAtLeast(1))
                    continue
                }
                val wire = CarMic.sealDownlink(session.info.outputKey, sequence, timestamp, counter, payload)
                session.socket.send(DatagramPacket(wire, wire.size, host, session.info.carDataPort))
                session.lastDownlinkAt = SystemClock.uptimeMillis()
                session.sent++
                sequence = (sequence + 1) and 0xFFFF
                timestamp += samples
                counter++
                next += 20
                val wait = next - SystemClock.uptimeMillis()
                if (wait > 0) Thread.sleep(wait)
            }
        } catch (error: Exception) {
            if (active === session) log("CARMIC: downlink interrupted - $error")
            if (session.info.format.opus) stop("Opus encoder failed", session)
        } finally {
            encoder?.close()
        }
    }

    /**
     * While a call is connected (CallState from the call notification), capture its far-end voice in the shell
     * (`USAGE_VOICE_COMMUNICATION` loopback, which also takes it off the phone speaker) and feed this stream's downlink.
     * A phone (PSTN) call's voice comes from the modem instead ([Active.phoneCall]).
     */
    private fun callAudioLoop(session: Active) {
        try {
            while (active === session) {
                val wanted =
                    io.github.ezn24.droidcar.call.CallState.current
                        ?.phase ==
                        io.github.ezn24.droidcar.call.CallState.Phase.ACTIVE
                val current = session.callAudio
                if (wanted && current == null) {
                    val rate = session.info.format.sampleRate
                    val pipe =
                        runCatching {
                            CarInputClient.service?.let {
                                if (session.phoneCall) it.startPhoneCallDownlink(rate) else it.startCallCapture(rate)
                            }
                        }.getOrNull()
                    if (pipe == null && session.phoneCall) {
                        phoneCallFailed = true
                        logService()
                        stop("the phone gives no call audio", session)
                        return
                    }
                    if (pipe == null) {
                        log("CARMIC: call voice capture unavailable (see /data/local/tmp/carinput_svc.log) - far end stays on the phone")
                        return
                    }
                    val audio = CallAudio(pipe, session.info.format.sampleRate)
                    session.callAudio = audio
                    log("CARMIC: call connected - far-end voice goes to the car")
                    Thread({ readCallAudio(session, audio) }, "car-call-audio-rx").apply {
                        isDaemon = true
                        start()
                    }
                } else if (wanted && session.phoneCall && current != null && phoneAudioStalled(session, current)) {
                    if (!reopenPhoneAudio(session)) return
                } else if (!wanted && current != null) {
                    closeCallAudio(session, "call ended")
                }
                Thread.sleep(CALL_POLL_MS)
            }
        } catch (_: InterruptedException) {
        } finally {
            closeCallAudio(session, "microphone stream ended")
        }
    }

    /**
     * Four of five calls on a Pixel 9 Pro XL got half a second of audio and then nothing, in both directions (issue #9,
     * 2026-12-17; why is not known, the fifth ran 22 s). Nothing for a second = open both again.
     */
    private fun phoneAudioStalled(
        session: Active,
        audio: CallAudio,
    ): Boolean {
        val now = SystemClock.uptimeMillis()
        val writing = session.writingSince
        return now - audio.lastAt > CALL_STALL_MS || (writing != 0L && now - writing > CALL_STALL_MS)
    }

    /** False = given up: the call goes back to the phone rather than staying silent on both ends. */
    private fun reopenPhoneAudio(session: Active): Boolean {
        val now = SystemClock.uptimeMillis()
        if (now - session.reopenedAt > CALL_STABLE_MS) session.reopens = 0
        session.reopens++
        session.reopenedAt = now
        val rate = session.info.format.sampleRate
        val service = CarInputClient.service
        val up = if (session.reopens > MAX_REOPENS) null else runCatching { service?.startPhoneCallUplink(rate) }.getOrNull()
        val down = if (up == null) null else runCatching { service?.startPhoneCallDownlink(rate) }.getOrNull()
        if (up == null || down == null || active !== session) {
            runCatching { up?.close() }
            runCatching { down?.close() }
            if (active !== session) return false
            phoneCallFailed = true
            log("CARMIC: the phone call's audio keeps stopping - back to the phone")
            stop("phone call audio stalled", session)
            return false
        }
        val old = session.output
        session.output = ParcelFileDescriptor.AutoCloseOutputStream(up)
        runCatching { old.close() }
        val audio = CallAudio(down, rate)
        session.callAudio = audio
        log("CARMIC: phone call audio stopped, opened again (try ${session.reopens})")
        Thread({ readCallAudio(session, audio) }, "car-call-audio-rx").apply {
            isDaemon = true
            start()
        }
        return true
    }

    /** The service's own reason for a refusal: its log is in no export otherwise. */
    private fun logService() {
        val lines = runCatching { CarInputClient.service?.recentLog() }.getOrNull().orEmpty().lines()
        lines.filter { "phone call" in it }.takeLast(12).forEach { log("SERVICE: $it") }
    }

    private fun readCallAudio(
        session: Active,
        audio: CallAudio,
    ) {
        val chunk = ByteArray(4096)
        try {
            ParcelFileDescriptor.AutoCloseInputStream(audio.pipe).use { input ->
                while (session.callAudio === audio) {
                    val read = input.read(chunk)
                    if (read < 0) break
                    if (read > 0) audio.put(chunk, read)
                }
            }
        } catch (error: Exception) {
            if (session.callAudio === audio) log("CARMIC: call voice capture ended - ${error.message}")
        }
    }

    private fun closeCallAudio(
        session: Active,
        reason: String,
    ) {
        val audio = session.callAudio ?: return
        session.callAudio = null
        runCatching { audio.pipe.close() }
        runCatching { CarInputClient.service?.stopCallCapture() }
        log("CARMIC: far-end voice back on the phone ($reason) frames=${session.callFrames} dropped=${audio.dropped}B")
        if (session.phoneCall) {
            // The capture thread writes how loud the call was once it has ended
            SystemClock.sleep(200)
            logService()
        }
    }

    private fun receiveLoop(
        session: Active,
        firstPacket: CountDownLatch,
    ) {
        val buffer = ByteArray(2048)
        val packet = DatagramPacket(buffer, buffer.size)
        var decoder: VoiceOpus? = null
        try {
            if (session.info.format.opus) decoder = VoiceOpus(false)
            while (active === session) {
                try {
                    packet.length = buffer.size
                    session.socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                val payload = CarMic.openPacket(session.info.inputKey, buffer, packet.length, opus = decoder != null)
                if (payload == null) {
                    session.badPackets++
                    if (session.badPackets <= 3) {
                        log("CARMIC: undecryptable packet len=${packet.length} from=${packet.address} (#${session.badPackets})")
                    }
                    if (session.badPackets == 1) diagnoseBadPacket(session, buffer.copyOf(packet.length))
                    continue
                }
                val pcm = if (decoder == null) payload else decoder.process(payload) ?: continue
                // What the assistant hears drives the glow (wire order is big-endian, the Opus decoder's output native)
                if (!session.phoneCall) {
                    io.github.ezn24.droidcar.assist.VoiceLevel
                        .feed(pcm, bigEndian = decoder == null, mic = true)
                }
                if (session.phoneCall) {
                    // A write fails while the call's audio is being opened again (callAudioLoop): that packet is lost
                    session.writingSince = SystemClock.uptimeMillis()
                    runCatching { session.output.write(pcm) }
                    session.writingSince = 0L
                } else {
                    session.output.write(pcm)
                }
                session.packets++
                firstPacket.countDown()
                session.lastPcmAt = SystemClock.uptimeMillis()
            }
        } catch (error: Exception) {
            if (active === session) log("CARMIC: receive ended - ${error.message}")
        } finally {
            decoder?.close()
            firstPacket.countDown()
            if (session.info.format.opus) stop("Opus receiver ended", session)
        }
    }

    /**
     * First undecryptable packet: try several keys/layouts and log which one decrypts (WinPlay's code reads the same as ours,
     * but all authentications failed in tests: locate the difference with data, not guesses). Only key fingerprints
     * are logged, never plaintext keys.
     */
    private fun diagnoseBadPacket(
        session: Active,
        packet: ByteArray,
    ) {
        val info = session.info
        val head = packet.copyOf(minOf(16, packet.size)).joinToString(" ") { "%02x".format(it) }
        val tail = packet.copyOfRange(maxOf(0, packet.size - 8), packet.size).joinToString(" ") { "%02x".format(it) }

        fun fp(key: ByteArray) = key.copyOf(4).joinToString("") { "%02x".format(it) }
        // If a JS receiver (WinPlay/Node) reads an int64 as Number, the connection ID in the salt is rounded to the shortest double decimal
        val jsId =
            java.math
                .BigDecimal(info.streamConnectionId.toDouble().toString())
                .toPlainString()
        val secret = boundSecret()
        val candidates =
            linkedMapOf(
                "input" to info.inputKey,
                "output" to info.outputKey,
            )
        if (secret != null) {
            candidates["input-js($jsId)"] =
                io.github.ezn24.droidcar.airplay.AirPlayCrypto.hkdfSha512(
                    secret,
                    "DataStream-Salt$jsId".toByteArray(),
                    "DataStream-Input-Encryption-Key".toByteArray(),
                )
        }
        val results =
            candidates.map { (name, key) ->
                val ok = CarMic.openPacket(key, packet) != null
                "$name(${fp(key)})=${if (ok) "ok" else "fail"}"
            }
        log(
            "CARMIC: diagnostics connId=${info.streamConnectionId} head=[$head] tail nonce=[$tail] " +
                results.joinToString(" "),
        )
    }

    private fun boundSecret(): ByteArray? = binding?.sharedSecret

    /** Wind down (any thread; idempotent): close send/receive, remove injection, TEARDOWN the mic stream. */
    fun stop(reason: String) = stop(reason, null)

    private fun stop(
        reason: String,
        expected: Active?,
    ) {
        val session =
            synchronized(lock) {
                if (expected != null && active !== expected) return
                active.also { active = null }
            } ?: return
        runCatching { session.socket.close() }
        runCatching { session.output.close() }
        runCatching { CarInputClient.service?.stopMicInjection() }
        session.client.teardownMicStream(session.info)
        session.afterwards?.invoke()
        log(
            "CARMIC: ended ($reason) received=${session.packets} bad=${session.badPackets} downlink=${session.sent} " +
                "elapsed=${(SystemClock.uptimeMillis() - session.startedAt) / 1000}s - phone microphone restored",
        )
    }

    /** The media stream returns only to a session that goes on: [detach] clears the binding first. */
    private fun mediaBack(
        bound: Binding,
        client: AirPlayClient,
    ) {
        if (binding !== bound || client.cancelled) return
        client.declareSpeechNow(SPEECH_NONE)
        bound.mediaStream(true)
    }

    /** speechMode as cp-bridge declares it around the car's microphone. */
    private const val SPEECH_ACTIVE = 1L
    private const val SPEECH_NONE = -1L
    private const val PRESS_DEBOUNCE_MS = 1_200L
    private const val SOCKET_TIMEOUT_MS = 500
    private const val FIRST_PACKET_WAIT_MS = 1_500L
    private const val WATCH_INTERVAL_MS = 400L
    private const val QUIET_STOP_MS = 2_000L
    private const val VOICE_BUTTON_GRACE_MS = 10_000L
    private const val MAX_SESSION_MS = 30 * 60_000L
    private const val RETRY_BACKOFF_MS = 15_000L
    private const val CALL_POLL_MS = 300L
    private const val CALL_STALL_MS = 1_000L
    private const val CALL_STABLE_MS = 10_000L
    private const val MAX_REOPENS = 4
    private const val MAX_CALL_BUFFER_MS = 200
}
