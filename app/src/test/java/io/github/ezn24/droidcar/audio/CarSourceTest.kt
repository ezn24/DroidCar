package io.github.ezn24.droidcar.audio

import android.view.KeyEvent
import io.github.ezn24.droidcar.HeadUnitProfile
import io.github.ezn24.droidcar.airplay.ModeTransfer
import io.github.ezn24.droidcar.airplay.StreamOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarSourceTest {
    private val bmw = CarSource(pauses = true, claims = true)
    private val other = CarSource(pauses = false, claims = true)

    @Test
    fun theRadioPausesTheMusicAndPlayingBringsItBack() {
        assertTrue(bmw.onTransfer(ModeTransfer.TAKE, "user", playing = true, now = 0))
        assertFalse(bmw.onPlaying(false, 100))
        assertTrue(bmw.onPlaying(true, 20_000))
        assertFalse("asked once", bmw.onPlaying(true, 20_100))
    }

    /** Magic-Car-Link box, issue #16: a TAKE at every start, with the music playing on. */
    @Test
    fun theFirstTakeOfASessionIsNoRadio() {
        assertFalse(bmw.onTransfer(ModeTransfer.TAKE, "InitMode", playing = true, now = 0))
        assertFalse(bmw.taken)
    }

    @Test
    fun otherCarsAreNotPaused() {
        assertFalse(other.onTransfer(ModeTransfer.TAKE, null, playing = true, now = 0))
        assertTrue(other.taken)
    }

    @Test
    fun aTrackChangeDoesNotTakeTheRadioOffTheAir() {
        other.onTransfer(ModeTransfer.TAKE, null, playing = true, now = 0)
        assertFalse(other.onPlaying(false, 5_000))
        assertFalse(other.onPlaying(true, 5_300))
        assertFalse(other.onPlaying(false, 6_000))
        assertTrue(other.onPlaying(true, 7_500))
    }

    @Test
    fun aLoanOrAReturnChangesNothing() {
        assertFalse(bmw.onTransfer(ModeTransfer.BORROW, null, playing = true, now = 0))
        assertFalse(bmw.taken)
        bmw.onTransfer(ModeTransfer.TAKE, null, playing = true, now = 0)
        bmw.onTransfer(ModeTransfer.UNTAKE, null, playing = false, now = 10)
        assertFalse(bmw.onPlaying(true, 60_000))
    }

    @Test
    fun onlyThePlayKeyOfTheSwitchItselfIsDropped() {
        bmw.onTransfer(ModeTransfer.TAKE, null, playing = true, now = 0)
        assertTrue(bmw.dropsKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 300))
        assertFalse(bmw.dropsKey(KeyEvent.KEYCODE_MEDIA_NEXT, 300))
        assertFalse(bmw.dropsKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 2_000))
    }

    @Test
    fun oneWheelPressReportedTwiceCountsOnce() {
        val guard = KeyRepeatGuard()
        val play = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        assertEquals(listOf(true, false, true), listOf(0L, 20L, 900L).map { guard.accepts(play, it) })
        assertTrue(guard.accepts(KeyEvent.KEYCODE_MEDIA_NEXT, 910))
    }

    @Test
    fun theRulesReachOnlyTheirCars() {
        val nbt = HeadUnitProfile.identify("BMW", "F20-NBTEvo-0716")
        assertTrue(nbt.endsMediaForVoice() && nbt.repeatsPlayKey())
        for (profile in HeadUnitProfile.entries - HeadUnitProfile.BMW_NBT_EVO) {
            assertFalse(profile.name, profile.endsMediaForVoice() || profile.repeatsPlayKey())
        }
        assertTrue(HeadUnitProfile.isBmw("BMW Group"))
        assertFalse(HeadUnitProfile.isBmw("Magic Tec."))
        assertTrue(StreamOrder.isBox("Magic Tec. Magic-Car-Link-1.00"))
        assertFalse(StreamOrder.isBox("BMW F20-NBTEvo-0716"))
    }
}
