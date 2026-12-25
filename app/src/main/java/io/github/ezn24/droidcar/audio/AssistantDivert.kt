package io.github.ezn24.droidcar.audio

/**
 * Tells the assistant's speech from a navigation prompt in what the navigation loopback records.
 *
 * On the S24 (One UI, Android 17) a player with `USAGE_ASSISTANT` and `CONTENT_TYPE_SPEECH` is routed to the loopback that
 * asks for `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE`, while the same app's `CONTENT_TYPE_SONIFICATION` chimes reach the
 * assistant loopback. Every Gemini reply so became a navigation prompt: played on the car's navigation stream, with the
 * main audio ducked (ChairPlay, 2026-12-24: route device of the reply = the navigation loopback's port).
 */
internal class SpeechSorter {
    enum class Playing { NAVIGATION, ASSISTANT, NEITHER }

    private var assistant = false
    private var voiceAt = NONE
    private var checkedAt = NONE

    /** True when this frame is the assistant's. [playing] is asked when a sound begins and then every [CHECK_MS]. */
    fun isAssistant(
        voice: Boolean,
        now: Long,
        playing: () -> Playing,
    ): Boolean {
        if (voice) {
            val begins = voiceAt == NONE || now - voiceAt > QUIET_MS
            voiceAt = now
            if (begins) assistant = false
            if (begins || now - checkedAt >= CHECK_MS) {
                checkedAt = now
                // NEITHER: the player has just stopped and this is its tail, so the answer stands
                when (playing()) {
                    Playing.NAVIGATION -> assistant = false
                    Playing.ASSISTANT -> assistant = true
                    Playing.NEITHER -> Unit
                }
            }
        }
        return assistant
    }

    companion object {
        const val CHECK_MS = 200L

        /** Silence after which the next sound is judged anew. */
        const val QUIET_MS = 600L
        private const val NONE = -1L
    }
}

/** Carries s16le frames from one loopback's reader to another's: mono, at the reading side's rate. */
internal class PcmBridge(
    private val outRate: Int,
) {
    private val ring = ShortArray(outRate * HOLD_MS / 1000)
    private var head = 0
    private var size = 0
    private var flowing = false

    /** Position of the next output sample between [last] (0) and the next input sample (1), in input samples. */
    private var phase = 0.0
    private var last = 0

    @Synchronized
    fun put(
        pcm: ByteArray,
        length: Int,
        rate: Int,
        channels: Int,
    ) {
        val step = rate.toDouble() / outRate
        val frameBytes = 2 * channels
        var i = 0
        while (i + frameBytes <= length) {
            var sum = 0
            for (c in 0 until channels) sum += sample(pcm, i + c * 2)
            val next = sum / channels
            while (phase < 1.0) {
                push((last + (next - last) * phase).toInt())
                phase += step
            }
            phase -= 1.0
            last = next
            i += frameBytes
        }
    }

    /**
     * Adds what is waiting to [out], the same sample on each of its [channels]; true when something was added. The two
     * readers run on their own clocks, so it starts with [LEAD_MS] in hand.
     */
    @Synchronized
    fun mixInto(
        out: ByteArray,
        length: Int,
        channels: Int = 1,
    ): Boolean {
        if (!flowing && size < outRate * LEAD_MS / 1000) return false
        flowing = true
        var heard = false
        var i = 0
        while (i + 2 * channels <= length) {
            if (size == 0) {
                flowing = false
                return heard
            }
            val add = ring[head].toInt()
            head = (head + 1) % ring.size
            size--
            heard = heard || add != 0
            for (c in 0 until channels) {
                val at = i + c * 2
                val v = (sample(out, at) + add).coerceIn(-32768, 32767)
                out[at] = v.toByte()
                out[at + 1] = (v shr 8).toByte()
            }
            i += 2 * channels
        }
        return heard
    }

    private fun push(value: Int) {
        if (size == ring.size) {
            head = (head + 1) % ring.size
            size--
        }
        ring[(head + size++) % ring.size] = value.toShort()
    }

    private fun sample(
        pcm: ByteArray,
        at: Int,
    ) = (pcm[at].toInt() and 255) or (pcm[at + 1].toInt() shl 8)

    private companion object {
        const val HOLD_MS = 400
        const val LEAD_MS = 40
    }
}
