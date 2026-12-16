package io.github.ezn24.droidcar.video

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoStallWatchdogTest {
    @Test
    fun noStallWhileFramesArrive() {
        val watchdog = VideoStallWatchdog()
        watchdog.onFrame(1_000)
        assertEquals(VideoStallWatchdog.Action.NONE, watchdog.check(5_999))
        watchdog.onFrame(5_999)
        assertEquals(VideoStallWatchdog.Action.NONE, watchdog.check(10_998))
    }

    @Test
    fun firstPollStartsTheClockInsteadOfReportingAStall() {
        val watchdog = VideoStallWatchdog()
        assertEquals(VideoStallWatchdog.Action.NONE, watchdog.check(100_000))
        assertEquals(VideoStallWatchdog.Action.NONE, watchdog.check(104_999))
        assertEquals(VideoStallWatchdog.Action.REQUEST_KEY_FRAME, watchdog.check(105_000))
    }

    @Test
    fun requestsKeyFramesWithSpacingThenOnlyReports() {
        val watchdog = VideoStallWatchdog()
        watchdog.onFrame(0)
        assertEquals(VideoStallWatchdog.Action.REQUEST_KEY_FRAME, watchdog.check(5_000))
        // Too soon for another request.
        assertEquals(VideoStallWatchdog.Action.NONE, watchdog.check(9_999))
        assertEquals(VideoStallWatchdog.Action.REQUEST_KEY_FRAME, watchdog.check(10_000))
        assertEquals(VideoStallWatchdog.Action.REQUEST_KEY_FRAME, watchdog.check(15_000))
        // Requests exhausted: report once, then at most every report interval.
        assertEquals(VideoStallWatchdog.Action.REPORT_STALLED, watchdog.check(20_000))
        assertEquals(VideoStallWatchdog.Action.NONE, watchdog.check(49_999))
        assertEquals(VideoStallWatchdog.Action.REPORT_STALLED, watchdog.check(50_000))
    }

    @Test
    fun frameArrivalResetsTheStall() {
        val watchdog = VideoStallWatchdog()
        watchdog.onFrame(0)
        assertEquals(VideoStallWatchdog.Action.REQUEST_KEY_FRAME, watchdog.check(5_000))
        watchdog.onFrame(6_000)
        assertEquals(VideoStallWatchdog.Action.NONE, watchdog.check(10_999))
        // A later stall starts over with a fresh set of key frame requests.
        assertEquals(VideoStallWatchdog.Action.REQUEST_KEY_FRAME, watchdog.check(11_000))
        assertEquals(5_000L, watchdog.frameAgeMs(11_000))
    }
}
