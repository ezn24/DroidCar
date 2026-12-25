package io.github.ezn24.droidcar.assist

import android.os.SystemClock
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Loudness of the voice the assistant is hearing (the car microphone audio injected into the phone) or saying (its
 * reply), for the glow. The glow used to follow only the assistant's phase, so it looked the same whether the driver
 * spoke or not, and nothing showed that the car microphone reached the assistant at all (owner, 2026-12-22).
 * Written by the audio threads, read once per frame by the compositor; no allocation.
 */
internal object VoiceLevel {
    @Volatile private var level = 0f

    @Volatile private var at = 0L

    /** Last frame of the car's microphone, and the last one that was part of a voice: what the driver is told he said. */
    @Volatile var micAt = 0L
        private set

    @Volatile var voiceAt = 0L
        private set
    private val voice = SustainedSound(minMs = 200L, gapMs = 200L)

    /** One frame of 16-bit PCM, big-endian as on the wire or little-endian as decoded / captured. */
    fun feed(
        pcm: ByteArray,
        offset: Int = 0,
        length: Int = pcm.size - offset,
        bigEndian: Boolean,
        mic: Boolean = false,
    ) {
        val samples = length / 2
        if (samples == 0 || offset < 0 || offset + length > pcm.size) return
        var sum = 0.0
        var i = offset
        val end = offset + length
        while (i + 1 < end) {
            val hi = if (bigEndian) pcm[i].toInt() else pcm[i + 1].toInt()
            val lo = if (bigEndian) pcm[i + 1].toInt() and 0xFF else pcm[i].toInt() and 0xFF
            val s = (hi shl 8) or lo
            sum += s.toDouble() * s
            i += 2
        }
        val loudness = normalized(sqrt(sum / samples))
        val now = SystemClock.uptimeMillis()
        level = loudness
        at = now
        if (mic) {
            micAt = now
            if (voice.feed(loudness >= VOICE_LEVEL, now)) voiceAt = now
        }
    }

    /** 0 when nothing arrived for [STALE_MS]: a microphone that stopped must not leave the glow pulsing. */
    fun current(now: Long = SystemClock.uptimeMillis()): Float = if (now - at > STALE_MS) 0f else level

    /** RMS to 0..1: -55 dBFS (a quiet cabin) is 0, -15 dBFS (speech close to the microphone) is 1. */
    internal fun normalized(rms: Double): Float {
        if (rms <= 0.0) return 0f
        val db = 20.0 * log10(rms / 32768.0)
        return ((db - FLOOR_DB) / (CEILING_DB - FLOOR_DB)).toFloat().coerceIn(0f, 1f)
    }

    /** -39 dBFS: above cabin noise, below speech at arm's length. */
    private const val VOICE_LEVEL = 0.4f
    private const val FLOOR_DB = -55.0
    private const val CEILING_DB = -15.0
    private const val STALE_MS = 300L
}
