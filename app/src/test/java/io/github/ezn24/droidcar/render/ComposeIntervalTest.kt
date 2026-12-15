package io.github.ezn24.droidcar.render

import io.github.ezn24.droidcar.capture.projectionCanvas
import io.github.ezn24.droidcar.launcher.projectionFps
import io.github.ezn24.droidcar.ui.fallbackRefreshRate
import org.junit.Assert.assertEquals
import org.junit.Test

/** Compose cadence: with new frames follow the target frame rate; within 1 second of going still 33ms; when still for a long time 1 frame per second. */
class ComposeIntervalTest {
    @Test
    fun phoneProbeNeverPinsThePanelToSixtyHz() {
        assertEquals(0f, fallbackRefreshRate(true, false, false))
        assertEquals(0f, fallbackRefreshRate(true, true, true))
        assertEquals(0f, fallbackRefreshRate(false, true, false))
        assertEquals(60f, fallbackRefreshRate(true, true, false))
    }

    @Test
    fun fixedVideoScalesOnlyTheVisibleCanvas() {
        assertEquals(1920 to 720, projectionCanvas(1920, 720, 100))
        assertEquals(1440 to 540, projectionCanvas(1920, 720, 75))
        assertEquals(900 to 1600, projectionCanvas(720, 1280, 125))
        assertEquals(300 to 180, projectionCanvas(800, 480, 30))
    }

    @Test
    fun receiverAndUserCapsApplyIndependentlyAcrossSessions() {
        assertEquals(30, projectionFps(60, 30))
        assertEquals(24, projectionFps(24, 60))
        assertEquals(60, projectionFps(60, 60))
        assertEquals(15, projectionFps(15, 30))
        assertEquals(66L, composeIntervalMs(false, 500, 15))
    }

    @Test
    fun newFramesFollowTargetFps() {
        assertEquals(16L, composeIntervalMs(hasNew = true, sinceChangeMs = 0, targetFps = 60))
        assertEquals(33L, composeIntervalMs(hasNew = true, sinceChangeMs = 0, targetFps = 30))
    }

    @Test
    fun justSettledKeepsFastHeartbeat() {
        assertEquals(33L, composeIntervalMs(hasNew = false, sinceChangeMs = 500, targetFps = 60))
    }

    @Test
    fun aSlowMapIsNotFilledUpWithCopies() {
        assertEquals(STILL_AFTER_MS, composeIntervalMs(hasNew = false, sinceChangeMs = 80, targetFps = 60))
        assertEquals(33L, composeIntervalMs(hasNew = false, sinceChangeMs = STILL_AFTER_MS, targetFps = 60))
    }

    @Test
    fun longIdleDropsToOneFramePerSecond() {
        assertEquals(1_000L, composeIntervalMs(hasNew = false, sinceChangeMs = 1_000, targetFps = 60))
        assertEquals(1_000L, composeIntervalMs(hasNew = false, sinceChangeMs = 60_000, targetFps = 30))
    }
}
