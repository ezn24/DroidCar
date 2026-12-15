package io.github.ezn24.droidcar.audio

import android.content.Context

/**
 * Per-channel volume of what DroidCar sends to the car (dock volume button, user request 2026-12-07). Applied to the
 * captured PCM before it is encoded, so it works with every protocol and leaves the phone's own volumes alone; the
 * car's knob still sets the overall level. Media covers everything in the media stream (CarPlay sends navigation
 * prompts there too); guidance is Android Auto's separate navigation channel.
 *
 * Levels are 0..[MAX_LEVEL] steps; [DEFAULT_LEVEL] is unity gain, lower steps follow a 3 dB curve, 0 is mute.
 */
object AudioGain {
    const val MAX_LEVEL = 10
    const val DEFAULT_LEVEL = 10
    private const val PREFS = "audio_gain"
    private const val KEY_MEDIA = "media"
    private const val KEY_GUIDANCE = "guidance"

    @Volatile var mediaLevel = DEFAULT_LEVEL
        private set

    @Volatile var guidanceLevel = DEFAULT_LEVEL
        private set

    /** Q15 factor per level, read on the audio threads. */
    @Volatile private var mediaQ15 = 32768

    @Volatile private var guidanceQ15 = 32768

    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    fun load(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        setLevels(p.getInt(KEY_MEDIA, DEFAULT_LEVEL), p.getInt(KEY_GUIDANCE, DEFAULT_LEVEL))
    }

    fun setMedia(
        context: Context,
        level: Int,
    ) {
        setLevels(level, guidanceLevel)
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_MEDIA, mediaLevel)
            .apply()
        listeners.forEach { runCatching { it() } }
    }

    fun setGuidance(
        context: Context,
        level: Int,
    ) {
        setLevels(mediaLevel, level)
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_GUIDANCE, guidanceLevel)
            .apply()
        listeners.forEach { runCatching { it() } }
    }

    fun addListener(l: () -> Unit) {
        listeners.add(l)
    }

    fun removeListener(l: () -> Unit) {
        listeners.remove(l)
    }

    private fun setLevels(
        media: Int,
        guidance: Int,
    ) {
        mediaLevel = media.coerceIn(0, MAX_LEVEL)
        guidanceLevel = guidance.coerceIn(0, MAX_LEVEL)
        mediaQ15 = q15Of(mediaLevel)
        guidanceQ15 = q15Of(guidanceLevel)
    }

    /** 0 = mute, MAX = unity, each step below 3 dB quieter. */
    internal fun q15Of(level: Int): Int =
        when {
            level <= 0 -> 0
            level >= MAX_LEVEL -> 32768
            else -> (32768.0 * Math.pow(10.0, -3.0 * (MAX_LEVEL - level) / 20.0)).toInt()
        }

    fun applyMedia(
        pcm: ByteArray,
        offset: Int,
        length: Int,
        bigEndian: Boolean = false,
    ) = scale(pcm, offset, length, if (MusicInterruption.duck) mediaQ15 / 4 else mediaQ15, bigEndian)

    fun applyGuidance(
        pcm: ByteArray,
        offset: Int,
        length: Int,
    ) = scale(pcm, offset, length, guidanceQ15, false)

    /** In-place s16 scaling; unity gain touches nothing. */
    internal fun scale(
        pcm: ByteArray,
        offset: Int,
        length: Int,
        q15: Int,
        bigEndian: Boolean,
    ) {
        if (q15 >= 32768) return
        var i = offset
        val end = offset + (length and 1.inv())
        while (i < end) {
            val lo = if (bigEndian) i + 1 else i
            val hi = if (bigEndian) i else i + 1
            val s = ((pcm[hi].toInt() shl 8) or (pcm[lo].toInt() and 0xFF)).toShort().toInt()
            val v = (s * q15) shr 15
            pcm[lo] = v.toByte()
            pcm[hi] = (v shr 8).toByte()
            i += 2
        }
    }
}
