package io.github.ezn24.droidcar.launcher

import io.github.ezn24.droidcar.airplay.VisibleArea
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SideSlopeTest {
    private fun manual(
        left: Int,
        right: Int,
        leftBottom: Int,
        rightBottom: Int,
    ) = ScreenSafety(SafetyMode.MANUAL, VisibleArea.Insets(left, 0, right, 0), listOf(0, 0, 0, 0), listOf(leftBottom, rightBottom))

    @Test
    fun straightSidesHaveNoSlope() {
        assertNull(manual(10, 20, 10, 20).sideSlope(1896, 554))
        assertNull(manual(10, 20, 10, 20).copy(mode = SafetyMode.AUTO).sideSlope(1896, 554))
    }

    @Test
    fun aRightSideNarrowingDownwardRunsStraightBetweenItsEnds() {
        // CT5-like: right side 20 % at the top, 3 % at the bottom
        val slope = manual(0, 20, 0, 3).sideSlope(1896, 554)!!
        assertNull(slope.leftAt(0))
        assertEquals(380, slope.rightAt(0))
        assertEquals(56, slope.rightAt(554))
        assertEquals((380 + 56) / 2, slope.rightAt(277))
    }

    @Test
    fun aBandTakesTheWiderEndOfItsRows() {
        val slope = manual(0, 20, 0, 3).sideSlope(1896, 554)!!
        // controls as a rectangle hold the wider end; the band near the bottom gets the narrow inset
        val controls = ControlInsets(0, 0, 380, 0)
        assertEquals(380, controls.band(0, 400, slope).right)
        val low = controls.band(454, 0, slope).right
        assertEquals(slope.rightAt(454), low)
    }

    @Test
    fun rectangularControlsUseTheWiderEnd() {
        val c = manual(0, 3, 0, 20).controls(1896, 554, null, null)
        assertEquals(380, c.right)
    }
}
