package io.github.ezn24.droidcar.audio

/** Ignore startup, a stopped source and isolated padding. Count only a window with active capture. */
internal object VwCaptureGuard {
    fun starved(
        fed: Long,
        padded: Int,
    ): Boolean = fed >= 32L && padded >= 8 && padded.toLong() * 100 >= fed
}
