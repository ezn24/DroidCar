package io.github.ezn24.droidcar.video

/**
 * Detects an encoder/composer that stopped producing frames while the session is otherwise alive.
 *
 * The drain loop keeps sending in-stream keepAlives even when no video frame arrives, so a wedged
 * encoder looks like a healthy session with a frozen picture on the head unit. A static dashboard
 * still produces about 1 fps from the composer, so several seconds without any frame is abnormal.
 * Recovery is deliberately gentle: ask for a key frame a few times (harmless when the pause is
 * legitimate, e.g. the head unit's own UI owns the screen), then only report the stall. Tearing
 * the session down here would turn a recoverable freeze into a full reconnect.
 */
class VideoStallWatchdog(
    private val stallAfterMs: Long = STALL_AFTER_MS,
    private val maxKeyFrameRequests: Int = MAX_KEY_FRAME_REQUESTS,
    private val reportIntervalMs: Long = REPORT_INTERVAL_MS,
) {
    enum class Action { NONE, REQUEST_KEY_FRAME, REPORT_STALLED }

    private var lastFrameAtMs: Long? = null
    private var keyFrameRequests = 0
    private var lastRequestAtMs = 0L
    private var lastReportAtMs = 0L

    /** A frame reached the wire: the stream is alive again, forget the stall. */
    fun onFrame(nowMs: Long) {
        lastFrameAtMs = nowMs
        keyFrameRequests = 0
        lastReportAtMs = 0L
    }

    /** Poll from the drain loop while no encoder output is available. */
    fun check(nowMs: Long): Action {
        val lastFrame =
            lastFrameAtMs ?: run {
                // No frame yet this session: start the clock at the first poll so a slow first
                // frame (encoder warm-up) is not mistaken for a stall.
                lastFrameAtMs = nowMs
                return Action.NONE
            }
        if (nowMs - lastFrame < stallAfterMs) return Action.NONE
        if (keyFrameRequests < maxKeyFrameRequests) {
            if (keyFrameRequests > 0 && nowMs - lastRequestAtMs < stallAfterMs) return Action.NONE
            keyFrameRequests++
            lastRequestAtMs = nowMs
            return Action.REQUEST_KEY_FRAME
        }
        if (lastReportAtMs == 0L || nowMs - lastReportAtMs >= reportIntervalMs) {
            lastReportAtMs = nowMs
            return Action.REPORT_STALLED
        }
        return Action.NONE
    }

    /** Milliseconds since the last frame, for the stall log line (null before the first poll). */
    fun frameAgeMs(nowMs: Long): Long? = lastFrameAtMs?.let { nowMs - it }

    companion object {
        const val STALL_AFTER_MS = 5_000L
        const val MAX_KEY_FRAME_REQUESTS = 3
        const val REPORT_INTERVAL_MS = 30_000L
    }
}
