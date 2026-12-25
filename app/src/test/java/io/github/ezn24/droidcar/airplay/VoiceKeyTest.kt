package io.github.ezn24.droidcar.airplay

import io.github.ezn24.droidcar.HeadUnitProfile
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceKeyTest {
    @Test
    fun buttonDownWakesEveryCar() {
        assertTrue(VoiceKey.isPress(2, 1, releaseCounts = false))
        assertTrue(VoiceKey.isPress(null, null, releaseCounts = false))
    }

    @Test
    fun prewarmAndReleaseOnlyCountOnTheBike() {
        val jetour = HeadUnitProfile.JETOUR_T1.voiceKeyOnRelease()
        val bike = HeadUnitProfile.CFMOTO_FA85.voiceKeyOnRelease()
        assertFalse(VoiceKey.isPress(1, null, jetour))
        assertFalse(VoiceKey.isPress(3, 1, jetour))
        assertFalse(VoiceKey.isPress(3, 1, HeadUnitProfile.GENERIC.voiceKeyOnRelease()))
        assertTrue(VoiceKey.isPress(3, 1, bike))
        assertFalse(VoiceKey.isPress(3, 2, bike))
    }
}
