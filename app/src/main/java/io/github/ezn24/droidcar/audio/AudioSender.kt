package io.github.ezn24.droidcar.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import io.github.ezn24.droidcar.airplay.AirPlayCrypto
import io.github.ezn24.droidcar.airplay.TimingServer
import io.github.ezn24.droidcar.net.CarNetwork
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean

/**
 * CarPlay main audio sender (phone -> head unit, RTP over UDP).
 *
 * Wire format (per DiPlay `AudioStream.kt` decrypt path and catplay `rtp_cipher_chacha.rs`):
 * ```
 * [RTP header 12B][PCM payload sealed with ChaCha20-Poly1305 + 16B tag][8B LE nonce]
 * ```
 *  - Encryption: ChaCha20-Poly1305; AAD = header bytes 4..12 (BE timestamp+ssrc,
 *    catplay's "modern AAD"; DiPlay decrypts over the same range)
 *  - nonce (12B) = 4 zero bytes + trailing 8 bytes (LE counter, from 0, +1 per packet) -> [AirPlayCrypto.nonce64]
 *  - RTP fields: version=2, PT=stream type (100=PCM path / 102=AAC-LC path;
 *    per catplay `payload_type = stream_type`),
 *    SSRC=0 (same as catplay), timestamp = cumulative sample frames, seq +1 per packet
 *  - **The first audio packet sets the Marker bit** (spec: the first packet after RECORD/FLUSH is marked so the
 *    receiver can split playback boundaries; catplay always sends false, but our audio stream joins
 *    only after RECORD, and the marker helps the receiver realign)
 *
 * Side channels:
 *  - **Sync packet**: [AudioSyncPacket] goes to the stream's `controlPort` every second to establish the RTP<->NTP anchor.
 *    (Without it the receiver can only guess from arrival time, and strict ones skip scheduling entirely; 2026-10-20 field test)
 *
 * Capture: `AudioPlaybackCapture` (Android 10+) grabs media/navigation audio played by other apps
 * (needs MediaProjection, the same grant as mirror mode). [SAMPLES_PER_PACKET] sample frames per packet
 * (48000Hz stereo 16-bit = 2048B payload, ~2084B packet, under the receiver's 4096B receive buffer).
 */
class AudioSender(
    private val host: String,
    private val dataPort: Int,
    private val streamKey: ByteArray,
    private val log: (String) -> Unit,
    /** Mute phone media volume (sound comes out of the car only). null = do nothing (tests). */
    private val context: android.content.Context? = null,
    /**
     * Capture sample rate (Hz): must match the format negotiated in SETUP (48k preferred; when the car
     * supports only 44.1k, AirPlayClient negotiates it). Default 48k.
     */
    private val sampleRate: Int = 48_000,
    /** Payload encoding: PCM (type=100 path) or AAC-LC (type=102 path). */
    private val codec: AudioCodec = AudioCodec.PCM,
    /** RTP stream type, for logging only (PT matches the SETUP type). */
    private val streamType: Long = 100L,
    /** Whether AAC frames get an ADTS header (see [AudioTuning.ADTS], for debugging the car's decode chain). */
    private val adtsFrames: Boolean = false,
    /**
     * Control port of this audio stream (given by the car in the SETUP reply). When >0 an [AudioSyncPacket]
     * is sent every [SYNC_INTERVAL_MILLIS] to establish the RTP<->NTP anchor; 0 = car gave none (old cars), audio only.
     */
    private val controlPort: Int = 0,
    private val guardVwCapture: Boolean = false,
    private val onUnderrun: (() -> Unit)? = null,
    private val entryEvoClock: Boolean = false,
    /**
     * PCM from somewhere other than the phone's whole output (navigation prompts for the alternate audio stream,
     * [CarPlayGuidance]): no capture is opened, phone volumes and the assistant mix are left alone. Little-endian s16
     * at [sampleRate] with [channels] channels, frames of [SAMPLES_PER_PACKET].
     */
    private val pcmSource: PcmSource? = null,
    /** PCM channels on the wire (1 for the mono navigation tiers of [CarPlayGuidance]); the AAC path stays stereo. */
    private val channels: Int = CHANNELS,
) {
    /** One frame: returns its length, 0 when none is there yet (after a short wait), < 0 when the source ended. */
    fun interface PcmSource {
        fun read(frame: ByteArray): Int
    }

    companion object {
        const val CHANNELS = 2

        private const val FAINT_PEAK = 400
        private const val FAINT_MILLIS = 3_000L

        /** Little-endian s16 that never gets louder than about -38 dB (silence included). */
        internal fun isFaint(
            pcm: ByteArray,
            length: Int,
        ): Boolean {
            var i = 0
            while (i + 1 < length) {
                val value = (pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)
                if (value > FAINT_PEAK || value < -FAINT_PEAK) return false
                i += 2
            }
            return true
        }

        /**
         * Sample frames per packet = AirPlay standard SPF 352 (catplay `MAX_FRAMES_PER_PACKET_PCM`,
         * verified on a real car). 48000/352 ~= 136 packets/s (7.33ms/packet).
         * 2026-10-17 field test: 512 frames (10.67ms/packet) produced no sound on the Audi receiver;
         * a packet length different from a real iPhone's may be dropped by receivers buffering at a fixed SPF.
         */
        const val SAMPLES_PER_PACKET = 352

        /** Payload bytes per packet (16-bit stereo). */
        const val PACKET_BYTES = SAMPLES_PER_PACKET * CHANNELS * 2

        /** Sync packet interval (spec: one per second). */
        const val SYNC_INTERVAL_MILLIS = 1_000L

        private const val RTP_HEADER_LEN = 12
        private const val TAG_SIZE = 16
        private const val NONCE_SIZE = 8

        private const val READ_TIMEOUT_QUIET_MILLIS = 500L

        /** Pacer send queue cap (packets). Steady state holds 0..2; beyond the cap the oldest is dropped. */
        const val SEND_QUEUE_CAP = 16

        /** Queue depth the pacer drains back to (extra packets per tick, each taking a future tick). */
        const val QUEUE_TARGET = 2

        /** The tick follows the measured capture rate within +-this percent. */
        const val TICK_ADJUST_PERCENT_MAX = 3L

        /** Window in which the capture feed rate is measured for the tick. */
        const val TICK_CALIB_WINDOW_NANOS = 10_000_000_000L

        /** A pacer stall longer than this skips ahead instead of sending late packets in a burst. */
        const val RESYNC_BEHIND_NANOS = 1_000_000_000L

        /** Packets to skip after a pacer stall of [behindNanos] (0 = catch up by sending). */
        internal fun resyncSkipPackets(
            behindNanos: Long,
            tickNanos: Long,
            thresholdNanos: Long,
        ): Long = if (behindNanos <= thresholdNanos || tickNanos <= 0) 0 else behindNanos / tickNanos

        /**
         * Wall time of sample [sampleTs] extrapolated from the last sent packet. The ts difference is in samples
         * (1e9 / sampleRate ns each), not packets. null = nothing sent yet.
         */
        internal fun paceAnchorNanosOf(
            sampleTs: Long,
            lastSentTs: Long,
            lastSentNanos: Long,
            sampleRate: Int,
        ): Long? =
            if (lastSentTs >= 0 && lastSentNanos > 0) {
                lastSentNanos + (sampleTs - lastSentTs) * 1_000_000_000L / sampleRate
            } else {
                null
            }

        /** Persistence key for the pre-mute media volume (restore target survives a process kill). */
        private const val KEY_SAVED_VOLUME = "audio_saved_media_volume"

        /** Samples (per channel) in one packet: an AAC frame, 20 ms of Opus, or our PCM chunk. */
        fun samplesPerPacket(codec: AudioCodec): Int =
            when (codec) {
                AudioCodec.AAC_LC -> AacLcEncoder.FRAME_SAMPLES
                AudioCodec.OPUS -> 960
                AudioCodec.PCM -> SAMPLES_PER_PACKET
            }

        /** Little-endian s16 -> big-endian s16 (swap every two bytes). The CarPlay wire format needs big-endian samples. */
        fun bigEndianS16(source: ByteArray): ByteArray {
            val out = source.copyOf()
            var index = 0
            while (index + 1 < out.size) {
                val tmp = out[index]
                out[index] = out[index + 1]
                out[index + 1] = tmp
                index += 2
            }
            return out
        }
    }

    private val running = AtomicBoolean(false)

    /** Idempotency gate for stop() (several teardown paths call it). */
    private val stopped = AtomicBoolean(false)
    private var socket: DatagramSocket? = null
    private var syncSocket: DatagramSocket? = null
    private var record: AudioRecord? = null
    private var thread: Thread? = null
    private var syncThread: Thread? = null

    // ---- Constant-rate sending (pacer; ported from upstream shaonialife/cardeck 90a3b6b..a813244) ----
    // Capture and AAC encoding stall now and then (REMOTE_SUBMIX pipe, encoder, system load). The RTP timestamp
    // counts content, so every stall left it permanently behind wall time and the receiver's playback delay grew
    // in steps (upstream car logs: one 0.4 s hole in 5 min = +0.4 s for the rest of the drive). Capture now only
    // queues; the pacer sends one packet per tick of wall time and fills an empty queue with a silence frame, so
    // ts stays linear with wall time and a stall becomes a short gap instead of added delay.
    private val sendQueue = java.util.concurrent.ArrayBlockingQueue<ByteArray>(SEND_QUEUE_CAP)
    private var pacerThread: Thread? = null

    /** Last sent packet (ts, nanoTime): fallback anchor for sync packets. */
    @Volatile private var lastSentTs = -1L

    @Volatile private var lastSentNanos = 0L

    /** Frames queued by capture (silent ones included): input of the tick calibration. */
    private val captureFedFrames =
        java.util.concurrent.atomic
            .AtomicLong(0)

    @Volatile
    private var promoteCapture = false
    private var silenceFilledPackets = 0
    private var queueDroppedPackets = 0
    private var resyncCount = 0

    /** Encoded silence frame for the AAC path, made once by a separate encoder (the capture encoder is single-threaded). */
    private var aacSilenceFrame: ByteArray? = null

    /**
     * Capture anchors: sample number [syncAnchorTs] (same unit as RTP ts, counted from capture) arrived at
     * [syncAnchorNanos]. Sync packets anchor ts to its capture time, not its send time: anchoring to send time put
     * the queue + encoder delay (~350 ms upstream) into the receiver's playback schedule (upstream 2c59047).
     */
    @Volatile private var capturedSamples = 0L

    @Volatile private var syncAnchorTs = -1L

    @Volatile private var syncAnchorNanos = 0L

    @Volatile private var prevAnchorTs = -1L

    @Volatile private var prevAnchorNanos = 0L

    /** Sample number -> capture time (nanoTime), extrapolated from the last two capture anchors; null = none yet. */
    internal fun captureTimeOf(sampleTs: Long): Long? {
        val t1 = syncAnchorTs
        val n1 = syncAnchorNanos
        if (t1 < 0 || n1 == 0L) return null
        val t0 = prevAnchorTs
        val n0 = prevAnchorNanos
        return if (t0 >= 0 && n0 > 0 && t1 > t0) {
            n1 + (sampleTs - t1) * (n1 - n0) / (t1 - t0)
        } else {
            n1 + (sampleTs - t1) * 1_000_000_000L / sampleRate
        }
    }

    internal fun setCaptureAnchorForTest(
        prevTs: Long,
        prevNanos: Long,
        ts: Long,
        nanos: Long,
    ) {
        prevAnchorTs = prevTs
        prevAnchorNanos = prevNanos
        syncAnchorTs = ts
        syncAnchorNanos = nanos
    }

    /** AAC-LC encoder (created only for [AudioCodec.AAC_LC]). */
    private var aacEncoder: AacLcEncoder? = null

    /** Only for [AudioCodec.OPUS]; used by the capture thread, which also closes it. */
    private var opusEncoder: VoiceOpus? = null
    private var opusSilenceFrame: ByteArray? = null

    /**
     * RTP cursors (originally locals in the capture loop). They are fields because the **sync-packet thread** must read
     * the current/next packet timestamp, or the anchor timestamp never matches packets actually sent.
     */
    @Volatile private var sequence = 0

    @Volatile private var timestamp = 0L

    @Volatile private var nonceCounter = 0L

    /** First-audio-packet marker (cleared once sent); the AAC self-check runs only once. */
    private var markerPending = true

    /** PCM bytes per packet/frame (PCM path = one packet's payload; AAC path = one frame's input). */
    private val framePcmBytes: Int
        get() = if (codec == AudioCodec.AAC_LC) AacLcEncoder.pcmBytes(CHANNELS) else samplesPerPacket(codec) * channels * 2

    /** Samples advanced per packet (AAC frame 1024, PCM packet 352). */
    private val samplesPerPacket: Long
        get() = samplesPerPacket(codec).toLong()

    /**
     * RTP SSRC: fixed 0 (catplay `prepare_header` uses 0 on real cars; DiPlay's receiver does not check).
     * 2026-10-17 field test: a random value gave no sound on the Audi receiver, since some head units tie the
     * SETUP-declared stream to its SSRC (non-zero is treated as an unknown stream and dropped).
     */
    private val ssrc = 0

    /** Capture+send statistics (for log rate limiting). */
    private var packetsSent = 0L
    private var bytesSent = 0L
    private var readFailures = 0

    val isRunning: Boolean get() = running.get()

    /** Phone media volume index before muting (-1 = not muted). */
    private var systemAudioInput: AudioCaptureRecovery? = null

    private var mutedOriginalVolume = -1
    private var silenceSince = 0L
    private var faintSince = 0L
    private var volumeRecoveryAttempted = false

    /**
     * Mute the phone's media output: once the audio channel is active sound comes only from the car (real CarPlay behavior).
     * Evidence (2026-10-10): playback capture reads from REMOTE_SUBMIX (before the volume stage),
     * so muting the phone stream volume **does not affect captured data**: phone silent, car plays normally.
     *
     * The restore value is persisted (SharedPreferences): a process kill/install update leaves no chance to restore,
     * and a later mute reading 0 would treat it as the "original volume", leaving the phone permanently muted after
     * disconnect (hit 2026-10-10).
     */
    private fun mutePhoneMedia() {
        val ctx = context ?: return
        try {
            val manager =
                ctx.getSystemService(android.content.Context.AUDIO_SERVICE)
                    as android.media.AudioManager
            if (mutedOriginalVolume >= 0) return
            val prefs = ctx.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
            val saved = prefs.getInt(KEY_SAVED_VOLUME, -1)
            val current = manager.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
            // Restore target: prefer the saved value from an unrestored earlier run; otherwise the current value (trusted only if >0)
            val restoreTarget =
                when {
                    saved > 0 -> saved
                    current > 0 -> current
                    else -> -1
                }
            if (restoreTarget > 0) {
                prefs.edit().putInt(KEY_SAVED_VOLUME, restoreTarget).apply()
            }
            mutedOriginalVolume = restoreTarget
            manager.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 0, 0)
            // Read-back check: the ROM's audio policy may reject or bounce the change immediately (volume stayed at its
            // original value in tests), leaving the phone speaker on, so the log must make that visible
            val after = manager.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
            log(
                "AUDIO: phone media output muted (original volume ${if (restoreTarget > 0) restoreTarget else "unknown"}, " +
                    "restored on disconnect) - read-back volume=$after" +
                    if (after != 0) " (WARNING: mute did not take effect, phone will still play)" else "",
            )
        } catch (error: Exception) {
            log("AUDIO: muting phone media failed - ${error.message}")
        }
    }

    /**
     * The system capture holds the sound after the phone's media volume: with that volume near the bottom the car got music
     * with peaks of about 130 of 32767, i.e. nothing audible (Pixel 9 Pro XL, issue #2, 2026-12-08). Once per stream, when
     * sound has stayed that quiet for [FAINT_MILLIS] and the volume is below half, it is raised; [stop] puts it back.
     */
    private fun raiseFaintPhoneVolume() {
        val ctx = context ?: return
        val manager = ctx.getSystemService(android.media.AudioManager::class.java) ?: return
        val stream = android.media.AudioManager.STREAM_MUSIC
        val max = manager.getStreamMaxVolume(stream)
        val current = manager.getStreamVolume(stream)
        if (!manager.isMusicActive) return
        volumeRecoveryAttempted = true
        if (current * 2 >= max) {
            log("AUDIO: captured sound is very quiet although the phone media volume is $current/$max - left as is")
            return
        }
        // 0 is never restored (see mutePhoneMedia): 1 is as good as silent
        mutedOriginalVolume = current.coerceAtLeast(1)
        ctx
            .getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_SAVED_VOLUME, mutedOriginalVolume)
            .apply()
        runCatching { manager.setStreamVolume(stream, max * 3 / 4, 0) }
            .onFailure { log("AUDIO: raising the phone media volume failed - ${it.message}") }
        log(
            "AUDIO: the car would hear almost nothing at phone media volume $current/$max - " +
                "raised to ${manager.getStreamVolume(stream)}, put back at the end",
        )
    }

    private fun restorePhoneMedia() {
        val ctx = context ?: return
        try {
            val manager =
                ctx.getSystemService(android.content.Context.AUDIO_SERVICE)
                    as android.media.AudioManager
            val prefs = ctx.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
            val target =
                when {
                    mutedOriginalVolume > 0 -> mutedOriginalVolume
                    else -> prefs.getInt(KEY_SAVED_VOLUME, -1)
                }
            if (target > 0) {
                manager.setStreamVolume(
                    android.media.AudioManager.STREAM_MUSIC,
                    target,
                    0,
                )
                log("AUDIO: phone media volume restored ($target)")
            } else {
                log("AUDIO: no valid original volume recorded, phone media left as is (adjust with the volume keys)")
            }
            prefs.edit().remove(KEY_SAVED_VOLUME).apply()
        } catch (error: Exception) {
            log("AUDIO: phone media volume not restored - $error")
        }
        mutedOriginalVolume = -1
    }

    /**
     * Starts audio sending. Needs MediaProjection (the authorization source for AudioPlaybackCapture).
     * Returns whether the capture loop was entered.
     */
    fun start(projection: MediaProjection?): Boolean {
        if (running.get()) return true
        stopped.set(false)
        silenceSince = 0L
        faintSince = 0L
        volumeRecoveryAttempted = false
        return try {
            val client = DatagramSocket().also { CarNetwork.bind(it, "audio RTP") }
            client.connect(InetAddress.getByName(host), dataPort)
            socket = client

            // For the AAC path bring up the encoder first: if it cannot be built there is no point capturing (also
            // avoids a "packets but no sound" illusion)
            if (codec == AudioCodec.AAC_LC) {
                val encoder = AacLcEncoder(sampleRate, CHANNELS, wrapAdts = adtsFrames, log = log)
                if (!encoder.start()) {
                    client.close()
                    socket = null
                    return false
                }
                aacEncoder = encoder
                aacSilenceFrame = encodeSilenceFrame()
                if (aacSilenceFrame == null) log("AUDIO: no AAC silence frame - pacer waits for content during gaps")
            }

            if (codec == AudioCodec.OPUS) {
                opusSilenceFrame = opusSilence()
                opusEncoder = VoiceOpus(true)
            }

            systemAudioInput = if (pcmSource == null) AudioCaptureRecovery.start(sampleRate, CHANNELS, log) else null
            if (pcmSource != null) {
                // Fed by the caller
            } else if (systemAudioInput != null) {
                log("AUDIO: using Shizuku system output capture (REMOTE_SUBMIX, microphone not captured)")
            } else {
                val captureConfig = buildCaptureConfig(requireNotNull(projection) { "system capture unavailable and no projection grant" })
                val audioFormat =
                    AudioFormat
                        .Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                        .build()
                val recorder =
                    AudioRecord
                        .Builder()
                        .setAudioPlaybackCaptureConfig(captureConfig)
                        .setAudioFormat(audioFormat)
                        .setBufferSizeInBytes(framePcmBytes * 8)
                        .build()
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    log("AUDIO: AudioRecord init failed (state=${recorder.state})")
                    runCatching { recorder.release() }
                    aacEncoder?.stop()
                    aacEncoder = null
                    client.close()
                    socket = null
                    return false
                }
                record = recorder
            }
            running.set(true)
            if (pcmSource == null) {
                AssistantAudio.attach(this, sampleRate, log)
                PhoneSoundMix.attach(this, sampleRate)
            }
            if (pcmSource != null) {
                // Leaves the phone's media volume to the main stream
            } else if (systemAudioInput == null &&
                context?.let {
                    io.github.ezn24.droidcar.launcher.settings.DisplayPrefs
                        .mutePhoneAudio(it)
                } == true
            ) {
                mutePhoneMedia()
            } else {
                restorePhoneMedia()
                log("AUDIO: keeping phone media volume so the system does not also mute playback capture")
            }
            log(
                "AUDIO: started (playback capture ${sampleRate}Hz stereo -> $host:$dataPort, " +
                    "path=t$streamType/${codec.name}, " +
                    if (codec == AudioCodec.AAC_LC) {
                        "1 AAC frame per packet (${AacLcEncoder.FRAME_SAMPLES} samples" +
                            (if (adtsFrames) ", ADTS wrapped)" else ", raw frames)")
                    } else {
                        "${SAMPLES_PER_PACKET} PCM frames per packet)"
                    },
            )

            // Start the sync-packet thread first: the earlier the anchor exists, the sooner the receiver can schedule playback
            startSyncLoop()

            // The pacer starts before capture: capture only queues, so there is no initial backlog
            Thread(
                {
                    try {
                        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
                    } catch (_: Exception) {
                    }
                    try {
                        runPacerLoop(samplesPerPacket * 1_000_000_000L / sampleRate)
                    } catch (error: Throwable) {
                        log("AUDIO: pacer exited abnormally - ${error.message}")
                    } finally {
                        stop()
                    }
                },
                "audio-pacer",
            ).apply {
                isDaemon = true
                start()
                pacerThread = this
            }

            Thread(
                {
                    try {
                        record?.startRecording()
                    } catch (error: Exception) {
                        log("AUDIO: capture start failed - ${error.message}")
                        stop()
                        return@Thread
                    }
                    runCaptureLoop()
                },
                "audio-capture",
            ).apply {
                isDaemon = true
                start()
                thread = this
            }
            true
        } catch (error: Exception) {
            log("AUDIO: start failed - ${error.message}")
            stop()
            false
        }
    }

    /**
     * Stops audio.
     *
     * There is more than one teardown path (capture thread finally, session-end callback, manual disconnect), so it is
     * called repeatedly and must be idempotent; otherwise "media volume restored" is logged twice, and if the user changed
     * the volume manually during the session, the second restore overwrites it with the stale value.
     */
    fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        running.set(false)
        AssistantAudio.detach(this)
        PhoneSoundMix.detach(this)
        val systemCapture = systemAudioInput != null
        // While the capture still takes the sound off the speaker, and volumes are kept per output: put back the raised one
        if (systemCapture) restorePhoneMedia()
        runCatching { systemAudioInput?.close() }
        systemAudioInput = null
        runCatching { record?.stop() }
        runCatching { record?.release() }
        record = null
        aacEncoder?.stop()
        aacEncoder = null
        runCatching { socket?.close() }
        socket = null
        runCatching { syncSocket?.close() }
        syncSocket = null
        syncThread = null
        thread = null
        pacerThread?.let {
            java.util.concurrent.locks.LockSupport
                .unpark(it)
        }
        pacerThread = null
        sendQueue.clear()
        if (!systemCapture && pcmSource == null) restorePhoneMedia()
        log("AUDIO: stopped (sent $packetsSent packets / ${bytesSent / 1024}KB)")
    }

    /** Capture config: common playback usages such as media/game/navigation (added one by one; skipped if the system rejects one). */
    private fun buildCaptureConfig(projection: MediaProjection): AudioPlaybackCaptureConfiguration {
        val builder = AudioPlaybackCaptureConfiguration.Builder(projection)
        listOf(
            AudioAttributes.USAGE_MEDIA,
            AudioAttributes.USAGE_GAME,
            AudioAttributes.USAGE_UNKNOWN,
            AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE,
            AudioAttributes.USAGE_ASSISTANCE_SONIFICATION,
            AudioAttributes.USAGE_ASSISTANT,
        ).forEach { usage ->
            runCatching { builder.addMatchingUsage(usage) }
        }
        return builder.build()
    }

    // ---- Audio sync packets (RTP timestamp <-> NTP, one per second) ----

    private fun startSyncLoop() {
        if (controlPort <= 0) {
            log("AUDIO: car gave no controlPort - not sending sync packets (relying on timestamps inside audio packets)")
            return
        }
        val client =
            try {
                DatagramSocket().apply {
                    CarNetwork.bind(this, "audio sync")
                    connect(InetAddress.getByName(host), controlPort)
                }
            } catch (error: Exception) {
                log("AUDIO: sync packet socket creation failed - ${error.message}")
                return
            }
        syncSocket = client
        log("AUDIO: sync packets enabled -> $host:$controlPort (one every ${SYNC_INTERVAL_MILLIS}ms, establishing the RTP<->NTP anchor)")
        val worker =
            Thread(
                {
                    val clock = if (entryEvoClock) EntryEvoClock(sampleRate) else null
                    if (clock != null) log("AUDIO: EntryEVO paced RTP sync at ${sampleRate}Hz")
                    var syncSequence = 0
                    var first = true
                    // The first send error ends the loop on purpose. Upstream tried retrying every second (and
                    // sending to dataPort when SETUP gives no controlPort) and reverted both on 2026-11-18: the
                    // build that played on the Audi stopped here, and the retries kept hitting a port the car had
                    // already refused.
                    try {
                        while (running.get() && !client.isClosed) {
                            val next = timestamp
                            val current = (next - samplesPerPacket).coerceAtLeast(0L)
                            val anchorNanos =
                                if (clock != null) {
                                    val paced = paceAnchorNanosOf(next, lastSentTs, lastSentNanos, sampleRate)
                                    clock.anchor(next, paced ?: System.nanoTime())
                                } else {
                                    captureTimeOf(next)
                                        ?: paceAnchorNanosOf(next, lastSentTs, lastSentNanos, sampleRate)
                                        ?: System.nanoTime()
                                }
                            val ntp = TimingServer.ntpFromNanos(anchorNanos)
                            val packet = AudioSyncPacket.build(syncSequence, current, next, ntp, first)
                            client.send(DatagramPacket(packet, packet.size))
                            syncSequence = (syncSequence + 1) and 0xFFFF
                            if (first) {
                                first = false
                                val lagMs = (System.nanoTime() - anchorNanos) / 1_000_000
                                log(
                                    "AUDIO: first sync packet sent (X bit=1) ts=$current->$next, anchor = " +
                                        "${if (clock == null) "capture time" else "paced RTP"} " +
                                        "(${lagMs}ms ago) - if the car is still silent it is not waiting on this anchor",
                                )
                            }
                            Thread.sleep(SYNC_INTERVAL_MILLIS)
                        }
                    } catch (error: Exception) {
                        if (running.get()) log("AUDIO: sync packet sending stopped - ${error.message}")
                    }
                },
                "audio-sync",
            )
        worker.isDaemon = true
        worker.start()
        syncThread = worker
    }

    // ---- Capture loop -> packetize and send ----

    private fun runCaptureLoop() {
        var promoted = false
        val recorder = record
        val systemInput = systemAudioInput
        val source = pcmSource
        if (recorder == null && systemInput == null && source == null) return
        val frameBytes = framePcmBytes
        val pcm = ByteArray(frameBytes)
        // Diagnostic sampling cadence: PCM ~125 packets/s (every 20s); AAC ~47 frames/s
        val diagnosticStride = if (codec == AudioCodec.AAC_LC) 600L else 1875L
        var capturedFrames = 0L
        val probeFrames = ArrayList<ByteArray>(8)
        var probeStarted = false
        try {
            while (running.get()) {
                val read =
                    try {
                        if (source != null) {
                            source.read(pcm)
                        } else if (systemInput != null) {
                            systemInput.read(pcm)
                        } else {
                            recorder!!.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
                        }
                    } catch (error: Exception) {
                        log("AUDIO: capture read error - ${error.message}")
                        break
                    }
                if (read < 0) {
                    if (systemInput != null || source != null) break
                    readFailures++
                    if (readFailures == 1 || readFailures % 100 == 0) {
                        log("AUDIO: capture error code $read ($readFailures consecutive)")
                    }
                    if (readFailures > 500) break
                    Thread.sleep(READ_TIMEOUT_QUIET_MILLIS)
                    continue
                }
                if (read < frameBytes) continue // Partial packet (buffer tail): drop, wait for the next full one
                readFailures = 0
                // Capture anchor for sync packets: once read returns, the last sample of this frame has arrived.
                capturedSamples += read / ((if (codec == AudioCodec.AAC_LC) CHANNELS else channels) * 2)
                prevAnchorTs = syncAnchorTs
                prevAnchorNanos = syncAnchorNanos
                syncAnchorTs = capturedSamples
                syncAnchorNanos = System.nanoTime()
                val captureNow = android.os.SystemClock.elapsedRealtime()
                var silent = true
                for (sampleIndex in 0 until read) {
                    if (pcm[sampleIndex] != 0.toByte()) {
                        silent = false
                        break
                    }
                }
                if (systemInput != null && !volumeRecoveryAttempted) {
                    if (!isFaint(pcm, read)) {
                        faintSince = 0L
                    } else if (faintSince == 0L) {
                        faintSince = captureNow
                    } else if (captureNow - faintSince >= FAINT_MILLIS) {
                        faintSince = captureNow
                        raiseFaintPhoneVolume()
                    }
                }
                // Dock volume panel, after the silence check so a muted car stream is not taken for a dead capture
                // (little-endian s16 here, before the wire swap / AAC encoder)
                if (source != null) {
                    AudioGain.applyGuidance(pcm, 0, read)
                } else {
                    AudioGain.applyMedia(pcm, 0, read)
                    if (AssistantAudio.mixMedia(this, pcm)) silent = false
                    if (PhoneSoundMix.mixMedia(this, pcm, CHANNELS)) silent = false
                }
                if (codec == AudioCodec.AAC_LC && !probeStarted && !silent && !isFaint(pcm, read)) {
                    probeStarted = true
                }
                if (!silent) {
                    silenceSince = 0L
                } else if (silenceSince == 0L) {
                    silenceSince = captureNow
                }
                if (!volumeRecoveryAttempted && mutedOriginalVolume > 0 && silent && captureNow - silenceSince >= 2000L) {
                    val manager = context?.getSystemService(android.media.AudioManager::class.java)
                    if (manager?.isMusicActive == true) {
                        volumeRecoveryAttempted = true
                        restorePhoneMedia()
                        log(
                            "AUDIO: playback capture stayed all-zero during playback, phone volume restored; " +
                                "if still silent, check whether the source app allows playback capture",
                        )
                    }
                }

                // Content diagnostics (2026-10-17): playback capture may return all zeros (app forbids capture / audio
                // routed to Bluetooth / nothing playing). With all zeros the car is silent while the phone still plays and the
                // user reports "sound is on the phone", so "nothing captured" must be distinguishable from "captured
                // but the car did not play".
                capturedFrames++
                // Counted per captured frame: with the pacer, `sequence` belongs to the send thread and can sit on
                // one value for several reads, which logged the same sample line three times.
                if (capturedFrames <= 3 || capturedFrames % diagnosticStride == 0L) {
                    var nonZero = 0
                    var peak = 0
                    var index = 0
                    while (index + 1 < read) {
                        val value = ((pcm[index + 1].toInt() and 0xFF) shl 8) or (pcm[index].toInt() and 0xFF)
                        val magnitude = if (value > 32767) 65536 - value else value
                        if (magnitude > peak) peak = magnitude
                        if (magnitude > 0) nonZero++
                        index += 2
                    }
                    val percent = nonZero * 100 / (read / 2).coerceAtLeast(1)
                    log(
                        "AUDIO: capture sample frame=$capturedFrames non-zero $percent% peak=$peak dockLevel=${AudioGain.mediaLevel}" +
                            if (peak == 0) {
                                " (WARNING: all zero: nothing captured - " +
                                    "the app may forbid playback capture or audio goes via Bluetooth)"
                            } else {
                                ""
                            },
                    )
                }

                // PCM path: one capture chunk = one packet; AAC path: feed one PCM frame, the encoder may emit 0~N frames
                val payloads: List<ByteArray> =
                    if (codec == AudioCodec.AAC_LC) {
                        val encoder = aacEncoder ?: break
                        encoder.encode(pcm, frameBytes)
                    } else if (codec == AudioCodec.OPUS) {
                        val encoder = opusEncoder ?: break
                        listOfNotNull(encoder.process(bigEndianS16(pcm)))
                    } else {
                        listOf(pcm)
                    }
                if (payloads.isEmpty()) continue

                // Include encoder lookahead and skip connection-time silence. Payloads are immutable.
                if (probeStarted && probeFrames.size < 8) {
                    for (payload in payloads) {
                        probeFrames.add(payload)
                        if (probeFrames.size == 8) {
                            verifyEncodedFrames(probeFrames)
                            break
                        }
                    }
                }

                // Queue only; the pacer sends on wall-time ticks. A full queue drops the oldest (a content hole the
                // car conceals) and means capture runs faster than the tick has adapted to so far.
                for (payload in payloads) {
                    // The PCM buffer is reused for the next read, so the queued copy must be its own array
                    val queued = if (codec == AudioCodec.PCM) payload.copyOf() else payload
                    if (source != null) {
                        // What was held while the stream was set up arrives at once: wait for room, dropping the oldest
                        // here cut off the beginning of every prompt
                        while (running.get() && !sendQueue.offer(queued, 50, java.util.concurrent.TimeUnit.MILLISECONDS)) Unit
                    } else if (!sendQueue.offer(queued)) {
                        sendQueue.poll()
                        sendQueue.offer(queued)
                        queueDroppedPackets++
                        if (queueDroppedPackets == 1 || queueDroppedPackets % 50 == 0) {
                            log("AUDIO: send queue full, dropped the oldest packet (total $queueDroppedPackets)")
                        }
                    }
                    captureFedFrames.incrementAndGet()
                    if (promoteCapture && !promoted) {
                        promoted = true
                        val applied =
                            runCatching {
                                val pid = android.os.Process.myTid()
                                if (android.os.Process.getThreadPriority(pid) > android.os.Process.THREAD_PRIORITY_AUDIO) {
                                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
                                }
                            }.isSuccess
                        log("AUDIO: VW3260 repeated capture underruns, audio thread priority applied=$applied")
                    }
                }
            }
        } catch (error: Throwable) {
            // An uncaught exception on a background thread kills the whole process: audio errors must never propagate
            log("AUDIO: capture thread exited abnormally - ${error.message}")
        } finally {
            opusEncoder?.close()
            opusEncoder = null
            stop()
        }
    }

    /** One encoded AAC frame of silence from a throwaway encoder (it needs 1-2 frames of lookahead). */
    private fun encodeSilenceFrame(): ByteArray? {
        val encoder = AacLcEncoder(sampleRate, CHANNELS, wrapAdts = adtsFrames, log = {})
        if (!encoder.start()) return null
        return try {
            val zeros = ByteArray(framePcmBytes)
            var frame: ByteArray? = null
            for (attempt in 0 until 8) {
                frame = encoder.encode(zeros, zeros.size).lastOrNull() ?: frame
                if (frame != null && attempt >= 2) break
            }
            frame
        } catch (_: Exception) {
            null
        } finally {
            encoder.stop()
        }
    }

    /** Filler for an empty queue: zero PCM, or the AAC silence frame (null = none, wait for content). */
    private fun silencePayload(): ByteArray? =
        when (codec) {
            AudioCodec.AAC_LC -> aacSilenceFrame
            AudioCodec.OPUS -> opusSilenceFrame
            AudioCodec.PCM -> ByteArray(framePcmBytes)
        }

    private fun opusSilence(): ByteArray? =
        VoiceOpus(true).use { encoder ->
            val zeros = ByteArray(framePcmBytes)
            (0 until 8).firstNotNullOfOrNull { encoder.process(zeros) }
        }

    /**
     * Sends one packet per tick of wall time: queued content first, silence when the queue is empty. A pacer stall
     * over [RESYNC_BEHIND_NANOS] skips ahead (late packets would be discarded by the receiver anyway); shorter ones
     * catch up by at most 12 packets. Extra packets that drain a deep queue take future ticks, so the send rate stays
     * equal to the tick (draining "for free" pushed ts ahead of wall time and grew the car's buffer +15 ms/s upstream).
     * The tick follows the measured capture rate (REMOTE_SUBMIX runs ~1.4% fast upstream), clamped to +-3%.
     */
    private fun runPacerLoop(tickNanos: Long) {
        var nextTick = -1L
        var lastLogAt = System.nanoTime()
        var effectiveTick = tickNanos
        var calibStartNanos = 0L
        var calibFedFrames = 0L
        var sentInLogWindow = 0L
        var lastSilenceCount = 0
        while (running.get()) {
            if (nextTick == -1L) {
                // The schedule starts with the first packet that can be sent
                val first = sendQueue.poll() ?: silencePayload()
                if (first == null) {
                    java.util.concurrent.locks.LockSupport
                        .parkNanos(2_000_000)
                    continue
                }
                if (!sendPayload(first)) break
                nextTick = System.nanoTime() + effectiveTick
                calibStartNanos = nextTick
                calibFedFrames = captureFedFrames.get()
                sentInLogWindow = 1
                continue
            }
            val now = System.nanoTime()
            if (now < nextTick) {
                java.util.concurrent.locks.LockSupport
                    .parkNanos(nextTick - now)
                continue
            }
            val behind = now - nextTick
            val skip = resyncSkipPackets(behind, effectiveTick, RESYNC_BEHIND_NANOS)
            if (skip > 0) {
                sequence = (sequence + skip.toInt()) and 0xFFFF
                timestamp += skip * samplesPerPacket
                nonceCounter += skip
                nextTick += skip * effectiveTick
                resyncCount++
                log("AUDIO: pacer stalled ${behind / 1_000_000}ms - skipped $skip packets (resync #$resyncCount)")
            }
            var failed = false
            var burst = 0
            while (running.get() && System.nanoTime() >= nextTick && burst < 12) {
                val payload = sendQueue.poll() ?: silencePayload()?.also { silenceFilledPackets++ }
                if (payload == null) {
                    // No silence frame (the AAC encoder could not make one): wait for content without advancing ts
                    java.util.concurrent.locks.LockSupport
                        .parkNanos(2_000_000)
                    break
                }
                if (!sendPayload(payload)) {
                    failed = true
                    break
                }
                nextTick += effectiveTick
                burst++
                sentInLogWindow++
            }
            if (failed || !running.get()) break
            var drained = 0
            while (running.get() && sendQueue.size > QUEUE_TARGET && drained < 2) {
                val extra = sendQueue.poll() ?: break
                if (!sendPayload(extra)) {
                    failed = true
                    break
                }
                nextTick += effectiveTick
                drained++
                sentInLogWindow++
            }
            if (failed || !running.get()) break
            val after = System.nanoTime()
            if (calibStartNanos > 0 && after - calibStartNanos >= TICK_CALIB_WINDOW_NANOS) {
                val fedNow = captureFedFrames.get()
                val fed = fedNow - calibFedFrames
                if ((guardVwCapture || onUnderrun != null) && !promoteCapture) {
                    if (VwCaptureGuard.starved(fed, silenceFilledPackets - lastSilenceCount)) {
                        if (guardVwCapture) promoteCapture = true else onUnderrun?.invoke()
                    }
                    lastSilenceCount = silenceFilledPackets
                }
                if (fed > 0) {
                    val lo = tickNanos * (100 - TICK_ADJUST_PERCENT_MAX) / 100
                    val hi = tickNanos * (100 + TICK_ADJUST_PERCENT_MAX) / 100
                    effectiveTick = ((after - calibStartNanos) / fed).coerceIn(lo, hi)
                }
                calibStartNanos = after
                calibFedFrames = fedNow
            }
            if (after - lastLogAt >= 30_000_000_000L) {
                val ppsX10 = sentInLogWindow * 10_000_000_000L / (after - lastLogAt)
                lastLogAt = after
                sentInLogWindow = 0
                log(
                    "AUDIO: streaming (total $packetsSent packets, ${bytesSent / 1024}KB, seq=$sequence ts=$timestamp, " +
                        "queue=${sendQueue.size} silence-filled=$silenceFilledPackets dropped=$queueDroppedPackets " +
                        "rate=${ppsX10 / 10}.${ppsX10 % 10}pps tick=${effectiveTick / 1000}us)",
                )
            }
        }
    }

    /** Packetize + send one packet (updates the seq/ts/nonce cursors). Returns false if the link is down. */
    private fun sendPayload(payload: ByteArray): Boolean {
        val wire = sealPacket(payload, sequence, timestamp, nonceCounter, markerPending)
        markerPending = false
        val sentTs = timestamp
        sequence = (sequence + 1) and 0xFFFF
        timestamp += samplesPerPacket
        nonceCounter++
        val client = socket ?: return false
        return try {
            client.send(DatagramPacket(wire, wire.size))
            packetsSent++
            bytesSent += wire.size
            lastSentTs = sentTs
            lastSentNanos = System.nanoTime()
            true
        } catch (error: IOException) {
            log("AUDIO: UDP send failed - ${error.message}")
            false
        }
    }

    /** Measures encoded content before encryption. Receiver playback must be checked separately. */
    private fun verifyEncodedFrames(frames: List<ByteArray>) {
        Thread(
            {
                try {
                    val result = AacLcEncoder.decodePeak(frames, sampleRate, CHANNELS)
                    if (result == null) {
                        log("AUDIO: AAC self-check inconclusive, no decoder output")
                    } else {
                        val (peak, samples) = result
                        log("AUDIO: AAC self-check after active PCM, decoded samples=$samples peak=$peak")
                    }
                } catch (error: Exception) {
                    log("AUDIO: self-check decode error - ${error.message}")
                }
            },
            "audio-selfcheck",
        ).apply {
            isDaemon = true
            start()
        }
    }

    /** Builds one RTP packet: plaintext PCM -> ChaCha20 seal -> [header][ciphertext+tag][nonce8]. (internal: tested directly) */
    internal fun sealPacket(
        pcm: ByteArray,
        sequence: Int,
        timestamp: Long,
        nonceCounter: Long,
        marker: Boolean = false,
    ): ByteArray {
        val header = buildRtpHeader(sequence, timestamp, marker)
        // AAD = header's timestamp+ssrc range (bytes 4..12), same as catplay "modern AAD" / DiPlay decrypt
        val aad = header.copyOfRange(4, RTP_HEADER_LEN)
        // Key point: the CarPlay wire format's LPCM is **big-endian** s16: the receiver does
        // byteSwapS16 back to little-endian before feeding AudioTrack (DiPlay AndroidMediaSink.kt:1687).
        // Android captures native little-endian, so we must swap here; skipping it yields "hiss" (2026-10-10 field test).
        //
        // The AAC path does not swap: an AAC bitstream is a byte stream, not 16-bit samples, and swapping
        // scrambles it (car decode fails -> packets but no sound).
        val wirePayload = if (codec == AudioCodec.PCM) bigEndianS16(pcm) else pcm
        val sealed = AirPlayCrypto.chachaSeal(streamKey, AirPlayCrypto.nonce64(nonceCounter), wirePayload, aad)
        val wire = ByteArray(RTP_HEADER_LEN + sealed.size + NONCE_SIZE)
        header.copyInto(wire, 0)
        sealed.copyInto(wire, RTP_HEADER_LEN)
        // Trailing 8-byte little-endian nonce (equals the low 8 bytes of AirPlayCrypto.nonce64)
        for (index in 0 until NONCE_SIZE) {
            wire[wire.size - NONCE_SIZE + index] =
                ((nonceCounter ushr (8 * index)) and 0xFF).toByte()
        }
        return wire
    }

    private fun buildRtpHeader(
        sequence: Int,
        timestamp: Long,
        marker: Boolean = false,
    ): ByteArray {
        val header = ByteArray(RTP_HEADER_LEN)
        header[0] = 0x80.toByte() // version=2
        // PT follows stream type (catplay `payload_type = stream_type`): 100=PCM path, 102=AAC path
        header[1] = ((if (marker) 0x80 else 0) or (streamType.toInt() and 0x7F)).toByte()
        header[2] = ((sequence ushr 8) and 0xFF).toByte()
        header[3] = (sequence and 0xFF).toByte()
        val ts = timestamp.toInt()
        header[4] = ((ts ushr 24) and 0xFF).toByte()
        header[5] = ((ts ushr 16) and 0xFF).toByte()
        header[6] = ((ts ushr 8) and 0xFF).toByte()
        header[7] = (ts and 0xFF).toByte()
        header[8] = ((ssrc ushr 24) and 0xFF).toByte()
        header[9] = ((ssrc ushr 16) and 0xFF).toByte()
        header[10] = ((ssrc ushr 8) and 0xFF).toByte()
        header[11] = (ssrc and 0xFF).toByte()
        return header
    }
}
