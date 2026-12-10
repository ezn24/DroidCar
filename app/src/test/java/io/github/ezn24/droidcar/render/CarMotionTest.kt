package io.github.ezn24.droidcar.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarMotionTest {
    @Test
    fun openReachesFullSizeAboutAsFastAsCarPlay() {
        // Measured on ChairPlay: the app is at full size about 85 ms after the tap
        assertTrue(CarMotion.OPEN.value(0.085f) > 0.75f)
        assertTrue(CarMotion.OPEN.settleMs in 150L..400L)
    }

    @Test
    fun settleOvershootsLikeTheIconOnHome() {
        val peak = (0..400 step 4).maxOf { CarMotion.SETTLE.value(it / 1000f) }
        assertTrue(peak > 1.02f)
        assertTrue(CarMotion.SETTLE.settleMs in 250L..700L)
    }

    @Test
    fun endsExactlyAtTheTarget() {
        assertEquals(0f, CarMotion.PANEL.at(0L), 0f)
        assertEquals(1f, CarMotion.PANEL.at(CarMotion.PANEL.settleMs), 0f)
    }
}
