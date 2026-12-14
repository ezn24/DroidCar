package io.github.ezn24.droidcar.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChairPlayFlowTest {
    @Test
    fun isolateReceivers() {
        assertTrue(ChairPlayFlow.matches("ChairPlay", "xcertplay"))
        assertFalse(ChairPlayFlow.matches("ChairPlay", "A2LL"))
        assertFalse(ChairPlayFlow.matches("BMW Group", "xcertplay"))
        assertFalse(ChairPlayFlow.matches("", null))
    }

    @Test
    fun longWritePausesOnlyItsOwnSurfaceAndRecovers() {
        val main = ChairPlayFlow()
        val alt = ChairPlayFlow()
        main.start(100)
        assertFalse(main.blocked(124))
        assertTrue(main.blocked(125))
        assertFalse(alt.blocked(125))
        assertEquals(26000L, main.finish(26100))
        assertFalse(main.blocked(26100))
        assertEquals(30, main.pace(26101, 60))
        assertEquals(20, main.pace(26101, 20))
        assertEquals(60, main.pace(28100, 60))
        assertEquals(60, alt.pace(26101, 60))
    }

    @Test
    fun normalWritePreservesFrameRate() {
        val main = ChairPlayFlow()
        main.start(10)
        main.finish(13)
        assertEquals(60, main.pace(14, 60))
        assertFalse(main.blocked(1000))
    }
}
