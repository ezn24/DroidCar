package io.github.ezn24.droidcar.video

import android.media.MediaCodec
import android.os.Bundle

/** Sample one second of transport feedback. Never exceed the codec/receiver's original budget. */
internal class AdaptiveBitrateController(
    private val maximum: Int,
    /** Every second with frames: was it congested, and was the bitrate already at its floor. */
    private val sampled: (congested: Boolean, atFloor: Boolean) -> Unit = { _, _ -> },
) {
    private val minimum = minOf(maximum, maxOf(1_500_000, maximum / 2))
    private var rate = maximum
    private var nextSample = -1L
    private var healthy = 0
    private var slow = 0
    private var peakPending = 0

    /**
     * [key]: a key frame (~550 KB against a 256 KB socket buffer) blocks its write by size alone, and a session start
     * sends two within 100 ms (the first one and the one the car asks for: slipstream's FA85 log, 2026-12-12), so its
     * write time is no sign of a congested link. Queued frames still count.
     */
    fun frame(
        now: Long,
        writeMs: Long,
        pending: Int,
        key: Boolean = false,
    ): Int? {
        if (nextSample < 0) nextSample = now + 1000
        if (writeMs >= 60 && !key) slow++
        peakPending = maxOf(peakPending, pending)
        if (now < nextSample) return null
        nextSample = now + 1000
        val congested = slow >= 2 || peakPending >= 3
        sampled(congested, rate <= minimum)
        healthy = if (slow == 0 && peakPending == 0) healthy + 1 else 0
        slow = 0
        peakPending = 0
        val target =
            when {
                congested -> (rate * 0.70).toInt().coerceAtLeast(minimum)
                healthy >= 5 -> (rate * 1.12).toInt().coerceAtMost(maximum)
                else -> return null
            }
        healthy = 0
        if (target == rate) return null
        rate = target
        return target
    }
}

/** Owned by a single encoder drain loop. No timers or callbacks survive teardown. */
internal class ProjectionFlow(
    maximum: Int,
    /** The main picture, whose link decides the frame rates ([StreamPace]); false for the cluster stream. */
    main: Boolean = true,
    private val log: (String) -> Unit,
) {
    private val watchdog = VideoStallWatchdog()
    private val rate =
        AdaptiveBitrateController(maximum) { congested, atFloor ->
            // An encoder that keeps its bitrate has nothing left to lower either
            if (main) StreamPace.current.sample(congested, atFloor || !adjustable)
        }
    private var adjustable = true

    fun waiting(requestKey: () -> Unit) {
        val now = android.os.SystemClock.uptimeMillis()
        when (watchdog.check(now)) {
            VideoStallWatchdog.Action.NONE -> Unit
            VideoStallWatchdog.Action.REQUEST_KEY_FRAME -> {
                log("VIDEO: no encoder output for ${watchdog.frameAgeMs(now)}ms, requesting key frame")
                requestKey()
            }
            VideoStallWatchdog.Action.REPORT_STALLED -> log("VIDEO: encoder stalled for ${watchdog.frameAgeMs(now)}ms")
        }
    }

    fun sent(
        codec: MediaCodec,
        started: Long,
        pending: Int = 0,
        key: Boolean = false,
    ) {
        val now = android.os.SystemClock.uptimeMillis()
        watchdog.onFrame(now)
        val next = rate.frame(now, now - started, pending, key) ?: return
        if (!adjustable) return
        try {
            codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, next) })
            log("VIDEO: transport feedback adjusted encoder to ${next / 1000} kbps")
        } catch (error: RuntimeException) {
            adjustable = false
            log("VIDEO: dynamic bitrate unavailable: ${error.message}")
        }
    }
}
