package io.github.ezn24.droidcar.audio

import io.github.ezn24.droidcar.audio.CallQuiet.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallQuietTest {
    private val quiet = CallQuiet()

    @Test
    fun thePhoneGoesQuietOnlyOnceTheCarHasTheCall() {
        assertEquals(Step.NONE, quiet.next(false, 0))
        assertEquals(Step.MUTE, quiet.next(true, 500))
        assertEquals(Step.NONE, quiet.next(false, 2_000))
    }

    @Test
    fun aCallThatFallsSilentGoesBackToThePhoneForGood() {
        quiet.next(true, 0)
        assertEquals(Step.UNMUTE, quiet.next(false, 3_000))
        assertEquals(Step.NONE, quiet.next(true, 3_100))
    }

    @Test
    fun aPauseInACallThatIsStillHeardChangesNothing() {
        quiet.next(true, 0)
        assertEquals(Step.NONE, quiet.next(true, 1_500))
        assertEquals(Step.NONE, quiet.next(false, 20_000))
        assertEquals(Step.NONE, quiet.next(true, 21_000))
    }

    @Test
    fun onlySamsungHasAKnownSwitch() {
        assertEquals("device_mute=true;direction=rx", CallQuiet.earpieceKey("samsung", true, true))
        assertEquals("device_mute=false;direction=rx", CallQuiet.earpieceKey("samsung", true, false))
        assertEquals("l_voice_rx_control_mode=1", CallQuiet.earpieceKey("Samsung", false, true))
        assertNull(CallQuiet.earpieceKey("Google", false, true))
        assertNull(CallQuiet.earpieceKey("Xiaomi", true, true))
    }
}
