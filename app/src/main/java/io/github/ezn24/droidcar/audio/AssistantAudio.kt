package io.github.ezn24.droidcar.audio

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import io.github.ezn24.droidcar.shizuku.CarInputClient

/** A single mono source consumed by either the duplex voice channel or the normal media sender. */
internal class AssistantPcm(
    private val rate: Int,
) {
    private val samples = ShortArray(rate / 5)
    private var head = 0
    private var size = 0
    private var remainder = 0

    @Synchronized
    fun put(frame: ByteArray) {
        for (i in 0 until frame.size - 1 step 2) {
            if (size == samples.size) {
                head = (head + 1) % samples.size
                size--
            }
            samples[(head + size++) % samples.size] = ((frame[i].toInt() and 255) or (frame[i + 1].toInt() shl 8)).toShort()
        }
    }

    /** Stereo s16le media or mono s16be CarPlay speech. Average source samples for lower voice rates. */
    @Synchronized
    fun mix(
        out: ByteArray,
        voiceRate: Int = 0,
    ): Boolean {
        val voice = voiceRate > 0
        val step = if (voice) 2 else 4
        var used = false
        var i = 0
        while (size > 0 && i + step <= out.size) {
            val count = if (voice) (rate + remainder) / voiceRate else 1
            if (size < count) break
            remainder = if (voice) (rate + remainder) % voiceRate else 0
            var sum = 0
            repeat(count) {
                sum += samples[head].toInt()
                head = (head + 1) % samples.size
                size--
            }
            val v = if (count == 0) samples[head].toInt() else sum / count
            if (voice) {
                out[i] = (v shr 8).toByte()
                out[i + 1] = v.toByte()
            } else {
                for (j in i..i + 2 step 2) {
                    val sample = (out[j].toInt() and 255) or (out[j + 1].toInt() shl 8)
                    val mixed = (sample + v).coerceIn(-32768, 32767)
                    out[j] = mixed.toByte()
                    out[j + 1] = (mixed shr 8).toByte()
                }
            }
            used = used || v != 0
            i += step
        }
        return used
    }
}

/**
 * Whether the assistant is still answering, or about to: it was heard just now, or it has not said anything since it
 * stopped listening (Gemini began 3.3 and 4.3 s after that, S24 2026-12-24). Times are uptime, 0 = never.
 */
internal fun assistantReplyPending(
    now: Long,
    listenedAt: Long,
    spokeAt: Long,
): Boolean =
    (spokeAt > 0L && now - spokeAt < REPLY_PAUSE_MS) ||
        (listenedAt > 0L && spokeAt <= listenedAt && now - listenedAt < REPLY_WAIT_MS)

private const val REPLY_PAUSE_MS = 2_000L
private const val REPLY_WAIT_MS = 8_000L

/** Only route USAGE_ASSISTANT when the session has a working media sender and the assistant was invoked. */
internal object AssistantAudio {
    private class Stream(
        val owner: Any,
        val rate: Int,
        val log: (String) -> Unit,
        val lane: CarLane?,
    ) {
        @Volatile var until = 0L

        @Volatile var buffer: AssistantPcm? = null
        var worker: Thread? = null
        var retryAt = 0L
    }

    @Volatile private var stream: Stream? = null

    @Synchronized
    fun attach(
        owner: Any,
        rate: Int,
        log: (String) -> Unit,
        lane: CarLane? = null,
    ) {
        stream?.let { detach(it.owner) }
        stream = Stream(owner, rate, log, lane)
    }

    @Synchronized
    fun detach(owner: Any) {
        val current = stream?.takeIf { it.owner === owner } ?: return
        stream = null
        current.until = 0
        current.worker?.interrupt()
    }

    @Volatile private var lastSpokeAt = 0L

    /** The assistant's reply was heard in the last 1.5 s (the car is told "speaking" only then). */
    fun speakingRecently(): Boolean = SystemClock.uptimeMillis() - lastSpokeAt < 1_500L

    @Volatile private var talkedAt = 0L

    @Volatile private var soundAt = 0L

    /** Any sound of it, a chime too, going on now or in the last 1.5 s. */
    fun soundingRecently(): Boolean = SystemClock.uptimeMillis() - soundAt < 1_500L

    /** Called (audio thread) when it starts to make a sound. */
    @Volatile var onSound: (() -> Unit)? = null

    /** A reply, not one of the assistant's chimes: sound for over a second, heard in the last 1.5 s. */
    fun talkingRecently(): Boolean = SystemClock.uptimeMillis() - talkedAt < 1_500L

    @Volatile private var listenedAt = 0L

    /** The car's voice stream has to stay up for the reply (see [assistantReplyPending]). */
    fun replyPending(): Boolean = stream?.buffer != null && assistantReplyPending(SystemClock.uptimeMillis(), listenedAt, lastSpokeAt)

    @Synchronized
    fun activity() {
        val current = stream ?: return
        listenedAt = SystemClock.uptimeMillis()
        current.until = SystemClock.uptimeMillis() + 12_000L
        if (current.worker != null || SystemClock.uptimeMillis() < current.retryAt) return
        current.worker =
            Thread({ capture(current) }, "assistant-reply").apply {
                isDaemon = true
                start()
            }
    }

    private fun capture(current: Stream) {
        val service = CarInputClient.service
        // The car's own channel for the assistant; without it the reply goes into the media stream
        val lane = current.lane?.takeIf { it.ready() }
        val rate = lane?.rate ?: current.rate
        var opened = false
        try {
            val pipe =
                synchronized(this) {
                    if (stream !== current) return
                    service?.startAssistantCapture(rate)
                } ?: error("no assistant loopback")
            opened = true
            ParcelFileDescriptor.AutoCloseInputStream(pipe).use { input ->
                val pcm = AssistantPcm(rate)
                if (lane == null) current.buffer = pcm
                val frame = ByteArray(rate / 50 * 2)
                var heard = false
                var peak = 0
                var quiet = 0
                val talk =
                    io.github.ezn24.droidcar.assist
                        .SustainedSound(minMs = 1_200L, gapMs = 500L)
                while (stream === current && SystemClock.uptimeMillis() < current.until) {
                    if (readPcmFrame(input, frame) < 0) break
                    if (frame.any { it.toInt() != 0 }) {
                        if (!heard) {
                            current.log(
                                "ASSIST: non-silent assistant audio received at $rate Hz${if (lane != null) " -> the car's assistant channel" else ""}",
                            )
                        }
                        heard = true
                        current.until = SystemClock.uptimeMillis() + 12_000L
                    }
                    if (heard) {
                        val level = framePeak(frame)
                        peak = maxOf(peak, level)
                        quiet = if (level == 0) quiet + 1 else 0
                        // One line per reply: whether it left the phone quiet or the car plays it quietly
                        if (quiet == 50 && peak > 0) {
                            current.log(
                                "ASSIST: reply over, peak=$peak of 32767",
                            )
                            peak = 0
                        }
                        if (level > 0) lastSpokeAt = SystemClock.uptimeMillis()
                        if (level > 0) {
                            val starts = !soundingRecently()
                            soundAt = SystemClock.uptimeMillis()
                            if (starts) onSound?.invoke()
                        }
                        if (talk.feed(level > 0, SystemClock.uptimeMillis())) talkedAt = SystemClock.uptimeMillis()
                        // The reply drives the glow too (captured PCM is native little-endian)
                        io.github.ezn24.droidcar.assist.VoiceLevel
                            .feed(frame, bigEndian = false)
                        val voice = level > 0
                        // Not lowered by the dock's navigation volume: at 7 of 10 every reply was 9 dB down (2026-12-31)
                        if (lane == null) {
                            pcm.put(frame)
                        } else if (!lane.send(frame, voice)) {
                            current.log("ASSIST: the car's assistant channel closed, the next reply goes into the media stream")
                            break
                        }
                    }
                }
            }
        } catch (e: Exception) {
            if (stream === current) current.log("ASSIST: assistant audio unavailable: ${e.message}")
        } finally {
            synchronized(this) {
                if (opened && (stream === current || stream?.worker == null)) runCatching { service?.stopAssistantCapture() }
                current.retryAt = SystemClock.uptimeMillis() + if (opened) 0L else 30_000L
                current.buffer = null
                current.worker = null
            }
        }
    }

    private fun framePeak(frame: ByteArray): Int {
        var peak = 0
        for (i in 0 until frame.size - 1 step 2) {
            peak = maxOf(peak, kotlin.math.abs((frame[i].toInt() and 255) or (frame[i + 1].toInt() shl 8)))
        }
        return peak
    }

    fun mixMedia(
        owner: Any,
        frame: ByteArray,
    ): Boolean {
        val current = stream ?: return false
        val pcm = current.buffer ?: return false
        if (current.owner !== owner || CarMicController.voiceDownlinkReady()) return false
        return pcm.mix(frame)
    }

    fun takeVoice(
        frame: ByteArray,
        rate: Int,
    ): Boolean {
        val pcm = stream?.buffer ?: return false
        frame.fill(0)
        return pcm.mix(frame, rate)
    }
}
