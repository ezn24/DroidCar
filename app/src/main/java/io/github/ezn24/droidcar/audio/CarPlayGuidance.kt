package io.github.ezn24.droidcar.audio

import io.github.ezn24.droidcar.airplay.AirPlayClient
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Navigation prompts on CarPlay's alternate audio stream (type 101, audioType `default`), so the car ducks the music and
 * applies its navigation volume, as it does for an iPhone. Before, every prompt went out inside the media stream.
 *
 * Facts (CarPlayStation, read only): a receiver lists type 101 tiers in /info `audioFormats`, treats 101 as the
 * navigation lane, ducks main audio while it is set up and stops ducking when the sender tears it down. So the stream
 * lives only for a prompt: SETUP when sound arrives, TEARDOWN after [IDLE_MS] of silence.
 *
 * The prompts come from the Shizuku service's loopback of `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE` (the one Android Auto
 * uses), which also takes them out of the phone's output and so out of the media stream. Frames that arrive while the
 * SETUP runs are held (at most [HOLD_FRAMES]). If the car refuses the stream or the loopback fails, the loopback is
 * closed and prompts go back to the media stream for the rest of the session. (unverified on a car)
 */
internal class CarPlayGuidance(
    private val client: AirPlayClient,
    private val sharedSecret: ByteArray,
    private val host: String,
    private val pick: Pick,
    private val lane: Lane = Lane.GUIDANCE,
    private val log: (String) -> Unit,
) {
    /**
     * [RINGTONE]: main audio (type 100) with audioType `alert`, output only, where Apple puts ringtones and timers (WWDC
     * 2016 session 723), so the car uses its ringer volume. It shares type 100 with the voice and call streams and some
     * cars end a stream by its type alone, so it makes way for them ([yieldMainAudio]) and is not opened beside them.
     * What cannot go there is mixed into the media stream ([PhoneSoundMix]), since the loopback keeps it off the phone.
     */
    enum class Lane(
        val tag: String,
        val what: String,
        val streamType: Long,
        val audioTypes: List<String>,
        val prefs: String,
        val idleMs: Long,
    ) {
        GUIDANCE("GUIDANCE", "navigation voice", 101L, listOf("default", "compatibility"), "car_guidance", 1_200L),

        // Ringtones pause between their rounds
        RINGTONE("RINGTONE", "ringtone", 100L, listOf("alert"), "car_ringtone", 2_500L),
    }

    /** A navigation tier and its channel count (the tiers are mostly mono: Audi MHI2 offers only 16 kHz mono). */
    data class Pick(
        val profile: AudioProfile,
        val channels: Int,
    )

    private enum class Phase { IDLE, OPENING, OPEN, CLOSING }

    private val profile = pick.profile
    private val running = AtomicBoolean(false)
    private var thread: Thread? = null
    private val frameBytes = AudioSender.samplesPerPacket(profile.codec) * pick.channels * 2

    /** Frames for the stream that is up (or coming up). */
    private val frames = ArrayBlockingQueue<ByteArray>(HOLD_FRAMES)

    /** [phase], [sender] and [stream] change together under this lock; no network call is made while holding it. */
    private val lock = Any()
    private var phase = Phase.IDLE
    private var sender: AudioSender? = null
    private var stream: AirPlayClient.AudioStreamInfo? = null

    @Volatile private var refused = false

    @Volatile private var yieldedUntil = 0L

    /** When the last SETUP went out: a car that ends the session right after it does not get another one. */
    @Volatile private var askedAt = 0L

    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        val pipe =
            runCatching {
                io.github.ezn24.droidcar.shizuku.CarInputClient.service
                    ?.let {
                        if (lane == Lane.RINGTONE) {
                            it.startRingtoneCapture(profile.sampleRate, pick.channels)
                        } else {
                            startGuidanceCapture(it, profile.sampleRate, pick.channels)
                        }
                    }
            }.getOrNull()
        if (pipe == null) {
            running.set(false)
            log("${lane.tag}: ${lane.what} could not be separated, it stays in the phone's output")
            return false
        }
        log("${lane.tag}: ${lane.what} goes to its own stream in the car (${profile.label}, ${pick.channels} ch)")
        if (lane == Lane.GUIDANCE) active = this else ringing = this
        thread =
            Thread({ relay(pipe) }, "carplay-guidance").apply {
                isDaemon = true
                start()
            }
        return true
    }

    /** The session is over: nothing is said to the car any more, its TEARDOWN covers this stream too. */
    fun stop(endedByCar: Boolean) {
        if (!running.compareAndSet(true, false)) return
        if (endedByCar && askedAt > 0L && android.os.SystemClock.elapsedRealtime() - askedAt < BLAME_MS) {
            rememberRefusal(lane)
            log("${lane.tag}: the car ended the session right after this stream was asked for - not asking this car again")
        }
        release()
    }

    private fun release() {
        if (active === this) active = null
        if (ringing === this) ringing = null
        thread = null
        stopCapture()
        val old =
            synchronized(lock) {
                phase = Phase.IDLE
                stream = null
                sender.also { sender = null }
            }
        old?.stop()
        frames.clear()
    }

    private fun stopCapture() {
        runCatching {
            io.github.ezn24.droidcar.shizuku.CarInputClient.service
                ?.let { if (lane == Lane.RINGTONE) it.stopRingtoneCapture() else it.stopGuidanceCapture() }
        }
    }

    private fun relay(pipe: android.os.ParcelFileDescriptor) {
        val input = android.os.ParcelFileDescriptor.AutoCloseInputStream(pipe)
        val frame = ByteArray(frameBytes)
        val gate = PromptGate(lane.idleMs)
        val backup = RingBackup()
        var prompts = 0
        try {
            while (running.get() && (!refused || lane == Lane.RINGTONE)) {
                if (readPcmFrame(input, frame) < 0) break
                val voice = frame.any { it.toInt() != 0 }
                val unanswered = lane == Lane.RINGTONE && backup.due(voice, android.os.SystemClock.elapsedRealtime())
                if (unanswered) close()
                if (lane == Lane.RINGTONE &&
                    (refused || unanswered || (synchronized(lock) { phase } == Phase.IDLE && !mainAudioFree()))
                ) {
                    while (true) PhoneSoundMix.put(PhoneSoundMix.Kind.RINGTONE, frames.poll() ?: break, profile.sampleRate, pick.channels)
                    PhoneSoundMix.put(PhoneSoundMix.Kind.RINGTONE, frame, profile.sampleRate, pick.channels)
                    gate.reset()
                    continue
                }
                val now = synchronized(lock) { phase }
                val step =
                    gate.next(
                        voice = voice,
                        now = android.os.SystemClock.elapsedRealtime(),
                        idle = now == Phase.IDLE,
                        open = now == Phase.OPEN,
                        drained = frames.isEmpty(),
                    )
                if (step.hold) {
                    val copy = frame.copyOf()
                    if (!frames.offer(copy)) {
                        frames.poll()
                        frames.offer(copy)
                    }
                }
                if (step.open) {
                    if (++prompts <= 3) log("${lane.tag}: ${lane.what} -> its own stream in the car")
                    open()
                }
                if (step.close) close()
            }
        } catch (error: Throwable) {
            log("${lane.tag}: relay ended - ${error.message}")
        } finally {
            runCatching { input.close() }
            // Refused, or the capture broke: prompts go back into the phone's output, which the media stream records
            if (running.compareAndSet(true, false)) release()
        }
    }

    private fun mainAudioFree() = android.os.SystemClock.elapsedRealtime() >= yieldedUntil && !CarMicController.streamUp()

    /**
     * A voice or call stream is about to be set up (the call was answered): the ringtone's stream ends first, and what
     * still rings goes into the media stream. Waits for a SETUP or TEARDOWN in flight, on the caller's background thread.
     */
    private fun yieldMainAudio() {
        yieldedUntil = android.os.SystemClock.elapsedRealtime() + YIELD_MS
        val giveUpAt = android.os.SystemClock.elapsedRealtime() + YIELD_WAIT_MS
        while (running.get() && android.os.SystemClock.elapsedRealtime() < giveUpAt) {
            when (synchronized(lock) { phase }) {
                Phase.IDLE -> return
                Phase.OPEN -> close()
                else -> Unit
            }
            Thread.sleep(20)
        }
    }

    private fun open() {
        synchronized(lock) { phase = Phase.OPENING }
        io.github.ezn24.droidcar.util.Bg.run("carplay-guidance-setup") {
            askedAt = android.os.SystemClock.elapsedRealtime()
            val info = client.runAudioStream(sharedSecret, profile, fixVolume = false)
            if (!running.get()) return@run
            if (info == null) {
                rememberRefusal(lane)
                log("${lane.tag}: the car did not open the stream - ${lane.what} stays in the media stream")
                refused = true
                return@run
            }
            if (!client.record()) log("${lane.tag}: RECORD for the stream not answered")
            val s =
                AudioSender(
                    host = host,
                    dataPort = info.dataPort,
                    streamKey = info.streamKey,
                    log = log,
                    sampleRate = info.sampleRate,
                    codec = profile.codec,
                    streamType = profile.streamType,
                    controlPort = info.controlPort,
                    pcmSource = ::readQueued,
                    channels = pick.channels,
                )
            if (!s.start(null)) {
                client.teardownAudioStream(info, profile)
                refused = true
                return@run
            }
            // The phone's own player has already stopped for a ringtone, there is nothing to lower
            if (lane == Lane.GUIDANCE) log("GUIDANCE: duckAudio ok=${client.duckAudio(true)}")
            val taken =
                synchronized(lock) {
                    if (running.get()) {
                        stream = info
                        sender = s
                        phase = Phase.OPEN
                    }
                    running.get()
                }
            // The session ended meanwhile
            if (!taken) s.stop()
        }
    }

    /** One frame of this prompt, or 0 when none is there yet (the pacer fills the gap with silence). */
    private fun readQueued(out: ByteArray): Int {
        val next = frames.poll(FRAME_WAIT_MS, TimeUnit.MILLISECONDS) ?: return if (running.get()) 0 else -1
        System.arraycopy(next, 0, out, 0, minOf(next.size, out.size))
        return out.size
    }

    /** Prompt over. Off the relay thread: the answers may take a while and the loopback must keep being read. */
    private fun close() {
        val info: AirPlayClient.AudioStreamInfo?
        val s: AudioSender?
        synchronized(lock) {
            if (phase != Phase.OPEN) return
            phase = Phase.CLOSING
            info = stream
            s = sender
            stream = null
            sender = null
        }
        io.github.ezn24.droidcar.util.Bg.run("carplay-guidance-close") {
            if (lane == Lane.GUIDANCE) client.duckAudio(false)
            s?.stop()
            info?.let { client.teardownAudioStream(it, profile) }
            log("${lane.tag}: stream closed")
            // Only now may the next prompt open one: a receiver may go by the stream type alone in TEARDOWN
            synchronized(lock) { if (phase == Phase.CLOSING) phase = Phase.IDLE }
        }
    }

    companion object {
        /** About 3 s of prompt while the SETUP runs (Audi's audio SETUP took up to 2.7 s). */
        const val HOLD_FRAMES = 400

        private const val OPUS_48K = 1L shl 30
        private const val FRAME_WAIT_MS = 50L

        /** A session the car ends this soon after a SETUP is put down to it. */
        private const val BLAME_MS = 5_000L

        /**
         * The VW3260 (issue #2) answered the microphone SETUP with 400 and reset every channel, so a car that refuses this
         * stream, or ends the session right after it, is not asked again by the same version (as `car_mic` does).
         */
        fun refusedBefore(lane: Lane = Lane.GUIDANCE): Boolean {
            val key = carKey() ?: return false
            return prefs(lane)?.getInt(key, 0) == io.github.ezn24.droidcar.BuildConfig.VERSION_CODE
        }

        private fun rememberRefusal(lane: Lane) {
            val key = carKey() ?: return
            prefs(lane)?.edit()?.putInt(key, io.github.ezn24.droidcar.BuildConfig.VERSION_CODE)?.apply()
        }

        private fun prefs(lane: Lane) =
            io.github.ezn24.droidcar.SessionController.appContext
                ?.getSharedPreferences(lane.prefs, android.content.Context.MODE_PRIVATE)

        private fun carKey(): String? =
            io.github.ezn24.droidcar.SessionController.appContext?.let {
                io.github.ezn24.droidcar.cars.KnownCars
                    .selectedCar(it)
                    ?.key
            }

        /**
         * PCM formats of a navigation tier, best first: bit, rate, channels (Apple's AirPlay format bits, as in
         * [io.github.ezn24.droidcar.airplay.CarMic]). Audi MHI2 K3663 offers stream 101 only 16 kHz mono (0x10) and
         * an iPhone takes 48 kHz mono (0x4000) where offered (emelin2004/mib2-carplay-hq-nav-prompts, 2026-12-11).
         */
        private val FORMATS =
            listOf(
                Triple(1L shl 14, 48_000, 1),
                Triple(1L shl 15, 48_000, 2),
                Triple(1L shl 10, 44_100, 1),
                Triple(1L shl 11, 44_100, 2),
                Triple(1L shl 8, 32_000, 1),
                Triple(1L shl 6, 24_000, 1),
                Triple(1L shl 4, 16_000, 1),
            )

        /** Navigation voice, with the notification sounds when the user wants them in the car (Android Auto uses it too). */
        fun startGuidanceCapture(
            service: io.github.ezn24.droidcar.shizuku.ICarInput,
            rate: Int,
            channels: Int,
        ): android.os.ParcelFileDescriptor? {
            runCatching { service.setNotificationsWithGuidance(notificationsWanted()) }
            runCatching { service.setNavigationApps(navigationApps()) }
            return service.startGuidanceCapture(rate, channels)
        }

        /**
         * Apps whose whole sound is a navigation voice, although they do not mark it as one: Amap drove 25 minutes on a
         * VW3263 (issue #14, 2026-12-25) without a single prompt in the navigation loopback, all of it in the music.
         */
        private val NAVIGATION_APPS = listOf("com.autonavi.minimap", "com.autonavi.minimap.car", "com.autonavi.amapauto")

        private fun navigationApps(): IntArray {
            val packages =
                io.github.ezn24.droidcar.SessionController.appContext
                    ?.packageManager ?: return IntArray(0)
            return NAVIGATION_APPS.mapNotNull { runCatching { packages.getPackageUid(it, 0) }.getOrNull() }.toIntArray()
        }

        fun notificationsWanted(): Boolean =
            io.github.ezn24.droidcar.SessionController.appContext?.let {
                io.github.ezn24.droidcar.launcher.settings.DisplayPrefs
                    .carNotificationSounds(it)
            } == true

        @Volatile private var ringing: CarPlayGuidance? = null

        /** Before another type 100 stream is asked for, see the member of the same name. */
        fun yieldMainAudio() {
            ringing?.yieldMainAudio()
        }

        /** The yielding stream's successor is up by then, and [CarMicController.streamUp] says so. */
        private const val YIELD_MS = 3_000L
        private const val YIELD_WAIT_MS = 1_500L

        /** The guidance relay of the running CarPlay session, if any. */
        @Volatile var active: CarPlayGuidance? = null
            private set

        /**
         * The navigation tier of a receiver's /info: type 101, audioType `default` (else `compatibility`), the best PCM
         * format of [FORMATS] it offers. Null when the receiver lists no type 101 tier we can feed. [opus]: a tier with
         * nothing but 48 kHz mono Opus (bit 30) counts too; so far only for the BMW MGU-35-P, which offers just that.
         */
        fun pickProfile(
            info: Map<*, *>?,
            lane: Lane = Lane.GUIDANCE,
            opus: Boolean = false,
            latencyMs: (String) -> Long,
        ): Pick? {
            val tiers =
                (info?.get("audioFormats") as? List<*>)
                    ?.mapNotNull { it as? Map<*, *> }
                    ?.filter { (it["type"] as? Number)?.toLong() == lane.streamType }
                    .orEmpty()
            for (type in lane.audioTypes) {
                val tier = tiers.firstOrNull { (it["audioType"] as? String)?.lowercase() == type } ?: continue
                val output = (tier["audioOutputFormats"] as? Number)?.toLong() ?: 0L
                for ((bit, rate, channels) in FORMATS) {
                    if (output and bit != 0L) {
                        return Pick(AudioProfile(type, bit, rate, latencyMs(type), lane.streamType), channels)
                    }
                }
                if (opus && output and OPUS_48K != 0L) {
                    return Pick(AudioProfile(type, OPUS_48K, 48_000, latencyMs(type), lane.streamType, AudioCodec.OPUS), 1)
                }
            }
            return null
        }
    }
}

/**
 * When a prompt's frames are kept and its stream opened and closed. A prompt may be over before the car has answered the
 * SETUP: the stream is then still opened, plays what was held, and is closed once that has drained.
 */
internal class PromptGate(
    private val idleMs: Long,
) {
    data class Step(
        val hold: Boolean,
        val open: Boolean,
        val close: Boolean,
    )

    private var lastVoiceAt = NONE

    /** The sound went another way: nothing is held or waiting to be opened. */
    fun reset() {
        lastVoiceAt = NONE
    }

    fun next(
        voice: Boolean,
        now: Long,
        idle: Boolean,
        open: Boolean,
        drained: Boolean,
    ): Step {
        if (voice) lastVoiceAt = now
        if (lastVoiceAt == NONE) return NOTHING
        val speaking = now - lastVoiceAt <= idleMs
        val close = !speaking && open && drained
        if (close) lastVoiceAt = NONE
        return Step(hold = speaking, open = idle, close = close)
    }

    private companion object {
        const val NONE = -1L
        val NOTHING = Step(hold = false, open = false, close = false)
    }
}

/**
 * A ringtone nobody reacts to may be one nobody hears: a car can accept the alert stream and play nothing. After
 * [AFTER_MS] of ringing the rest of it goes into the media stream, until the phone has been quiet for [OVER_MS].
 */
internal class RingBackup {
    private var since = NONE
    private var lastVoiceAt = NONE

    fun due(
        voice: Boolean,
        now: Long,
    ): Boolean {
        if (voice) {
            if (since == NONE) since = now
            lastVoiceAt = now
        } else if (since != NONE && now - lastVoiceAt >= OVER_MS) {
            since = NONE
        }
        return since != NONE && now - since >= AFTER_MS
    }

    companion object {
        const val AFTER_MS = 6_000L

        /** Longer than the pause between two rounds of a ringtone. */
        const val OVER_MS = 6_000L
        private const val NONE = -1L
    }
}
