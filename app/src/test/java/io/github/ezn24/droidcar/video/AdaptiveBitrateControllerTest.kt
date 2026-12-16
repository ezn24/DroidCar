package io.github.ezn24.droidcar.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveBitrateControllerTest {
    @Test
    fun backsOffAndReturnsToNegotiatedCeiling() {
        val rate = AdaptiveBitrateController(8_000_000)
        assertNull(rate.frame(0, 0, 0))
        assertEquals(5_600_000, rate.frame(1000, 0, 3))
        assertEquals(4_000_000, rate.frame(2000, 0, 4))
        assertNull(rate.frame(3000, 0, 4))
        val changes = (4L..60L).mapNotNull { rate.frame(it * 1000, 0, 0) }
        assertEquals(8_000_000, changes.last())
        assertTrue(changes.all { it <= 8_000_000 })
    }

    @Test
    fun aSingleSlowWriteDoesNotReduceQuality() {
        val rate = AdaptiveBitrateController(4_000_000)
        assertNull(rate.frame(0, 90, 0))
        assertNull(rate.frame(1000, 0, 0))
        assertNull(rate.frame(1200, 70, 0))
        assertEquals(2_800_000, rate.frame(2000, 60, 0))
    }

    @Test
    fun slowKeyFramesAreNotCongestion() {
        val rate = AdaptiveBitrateController(4_000_000)
        assertNull(rate.frame(0, 0, 0))
        assertNull(rate.frame(400, 120, 0, key = true))
        assertNull(rate.frame(450, 110, 0, key = true))
        assertNull(rate.frame(1000, 0, 0))
        // queued frames still mean congestion, key frame or not
        assertEquals(2_800_000, rate.frame(2000, 120, 3, key = true))
    }
}
