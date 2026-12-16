package io.github.ezn24.droidcar.audio

import io.github.ezn24.droidcar.HeadUnitProfile

internal object EntryEvoAudio {
    fun matches(model: String?): Boolean = HeadUnitProfile.BMW_ENTRY_EVO_G01.isModel(model)

    fun isMedia(profile: AudioProfile): Boolean =
        profile.streamType == 102L && profile.audioType == "media" && profile.codec == AudioCodec.AAC_LC

    // Older builds treated a long-lived 44.1 kHz session as proof of good playback.
    // Only promote a declared, non-rejected alternative within the same media path.
    fun prefer48(
        ordered: List<AudioProfile>,
        rejected: Set<String>,
    ): List<AudioProfile> {
        val first = ordered.firstOrNull() ?: return ordered
        if (!isMedia(first) || first.sampleRate != 44_100) return ordered
        val preferred = ordered.firstOrNull { isMedia(it) && it.sampleRate == 48_000 && it.key !in rejected } ?: return ordered
        return listOf(preferred) + (ordered - preferred)
    }
}

/** Called once per sync interval. Extrapolate at the negotiated rate, allowing slow pacer drift
 * without converting bursty REMOTE_SUBMIX reads into abrupt changes of playback speed.
 */
internal class EntryEvoClock(
    private val sampleRate: Int,
) {
    private var previousTs = -1L
    private var previousTime = 0L

    fun anchor(
        ts: Long,
        observedNanos: Long,
    ): Long {
        if (previousTs == ts) return previousTime
        val elapsed = (ts - previousTs) * 1_000_000_000L / sampleRate
        val expected = previousTime + elapsed
        previousTime =
            if (previousTs < 0 || ts < previousTs || elapsed > 3_000_000_000L) {
                observedNanos
            } else {
                val limit = elapsed / 1000
                expected + (observedNanos - expected).coerceIn(-limit, limit)
            }
        previousTs = ts
        return previousTime
    }
}
