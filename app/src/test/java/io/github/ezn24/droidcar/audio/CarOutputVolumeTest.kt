package io.github.ezn24.droidcar.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarOutputVolumeTest {
    @Test
    fun climbsToFullOneStepAtATime() {
        assertEquals(10, CarOutputVolume.nextStep(expected = 9, current = 9, max = 15))
        assertNull(CarOutputVolume.nextStep(expected = 15, current = 15, max = 15))
    }

    @Test
    fun theVolumeKeysEndIt() {
        assertNull(CarOutputVolume.nextStep(expected = 12, current = 8, max = 15))
    }
}
