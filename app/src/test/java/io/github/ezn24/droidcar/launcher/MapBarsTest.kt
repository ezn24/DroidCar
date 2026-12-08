package io.github.ezn24.droidcar.launcher

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapBarsTest {
    private fun map(
        left: Int,
        right: Int,
    ) = LetterboxActivity("a.map", "a.map/.Main", 21, true, null, PixelBounds(left, 0, right, 612), PixelBounds(0, 0, 686, 612))

    @Test
    fun portraitWindowHasBarsAndFullOneNot() {
        assertTrue(hasBars(map(205, 481)))
        assertFalse(hasBars(map(0, 686)))
        assertFalse(hasBars(map(10, 676)))
    }
}
