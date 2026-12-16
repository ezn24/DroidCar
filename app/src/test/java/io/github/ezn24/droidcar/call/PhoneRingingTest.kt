package io.github.ezn24.droidcar.call

import android.media.AudioManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneRingingTest {
    @Test
    fun ringerModeKeepsAPhoneCallRinging() {
        assertTrue(CallState.phoneStillRings(phoneApp = true, mode = AudioManager.MODE_RINGTONE))
    }

    @Test
    fun answeredDialledAndVoipCallsAreNotHeld() {
        assertFalse(CallState.phoneStillRings(phoneApp = true, mode = AudioManager.MODE_IN_CALL))
        assertFalse(CallState.phoneStillRings(phoneApp = true, mode = null))
        assertFalse(CallState.phoneStillRings(phoneApp = false, mode = AudioManager.MODE_RINGTONE))
    }
}
