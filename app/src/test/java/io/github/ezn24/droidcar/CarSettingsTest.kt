package io.github.ezn24.droidcar

import io.github.ezn24.droidcar.audio.interruptionMode
import io.github.ezn24.droidcar.launcher.dockHit
import io.github.ezn24.droidcar.notifications.redactBanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarSettingsTest {
    @Test
    fun bottomDockIgnoresDrivingSide() {
        for (right in listOf(false, true)) {
            assertFalse(dockHit(0, 599, true, right, 600, 1280, 1280))
            assertTrue(dockHit(1279, 600, true, right, 600, 1280, 1280))
        }
    }

    @Test
    fun sideDockTouchesStayInsideStrip() {
        assertTrue(dockHit(119, 0, false, false, 720, 1280, 120))
        assertFalse(dockHit(120, 0, false, false, 720, 1280, 120))
        assertFalse(dockHit(1159, 0, false, true, 720, 1280, 120))
        assertTrue(dockHit(1160, 0, false, true, 720, 1280, 120))
    }

    @Test
    fun privacyAndLockBothHideMessage() {
        assertTrue(redactBanner(true, false))
        assertTrue(redactBanner(false, true))
        assertTrue(redactBanner(true, true))
        assertFalse(redactBanner(false, false))
    }

    @Test
    fun pauseWinsWhileInterruptionsOverlap() {
        assertEquals(2, interruptionMode(2, 1))
        assertEquals(2, interruptionMode(1, 2))
        assertEquals(1, interruptionMode(0, 1))
        assertEquals(0, interruptionMode(0, 0))
    }
}
