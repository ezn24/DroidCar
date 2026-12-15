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

/** Only route USAGE_ASSISTANT when the session has a working media sender and the assistant was invoked. */
internal object AssistantAudio {
    private class Stream(
        val owner: Any,
        val rate: Int,
        val log: (String) -> Unit,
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
    ) {
        stream?.let { detach(it.owner) }
        stream = Stream(owner, rate, log)
    }

    @Synchronized
    fun detach(owner: Any) {
        val current = stream?.takeIf { it.owner === owner } ?: return
        stream = null
        current.until = 0
        current.worker?.interrupt()
    }

    @Synchronized
    fun activity() {
        val current = stream ?: return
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
        var opened = false
        try {
            val pipe =
                synchronized(this) {
                    if (stream !== current) return
                    service?.startAssistantCapture(current.rate)
                } ?: error("no assistant loopback")
            opened = true
            ParcelFileDescriptor.AutoCloseInputStream(pipe).use { input ->
                val pcm = AssistantPcm(current.rate)
                current.buffer = pcm
                val frame = ByteArray(current.rate / 50 * 2)
                var heard = false
                while (stream === current && SystemClock.uptimeMillis() < current.until) {
                    if (readPcmFrame(input, frame) < 0) break
                    if (frame.any { it.toInt() != 0 }) {
                        if (!heard) current.log("ASSIST: non-silent assistant audio received at ${current.rate} Hz")
                        heard = true
                        current.until = SystemClock.uptimeMillis() + 12_000L
                    }
                    if (heard) {
                        AudioGain.applyGuidance(frame, 0, frame.size)
                        pcm.put(frame)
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
