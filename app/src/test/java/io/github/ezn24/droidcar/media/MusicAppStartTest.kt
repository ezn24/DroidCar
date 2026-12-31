package io.github.ezn24.droidcar.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicAppStartTest {
    @Test
    fun aVideoAppDoesNotGetTheKey() {
        assertTrue(MusicAppStart.bySystem("com.spotify.music", "com.spotify.music"))
        assertFalse(MusicAppStart.bySystem("com.spotify.music", "com.google.android.youtube"))
        assertFalse(MusicAppStart.bySystem("com.spotify.music", null))
    }

    @Test
    fun theOldModeIsRead() {
        val s24 = "CONTROL_AUDIO: foreground; time=+30s795ms ago; rejectTime=+37d23h19m17s230ms ago (running)"
        assertEquals("foreground", BackgroundAudio.modeOf(s24, "CONTROL_AUDIO"))
        assertEquals("ignore", BackgroundAudio.modeOf("Uid mode: X: allow\nCONTROL_AUDIO: ignore", "CONTROL_AUDIO"))
        assertNull(BackgroundAudio.modeOf("CONTROL_AUDIO_PARTIAL: allow", "CONTROL_AUDIO"))
        assertEquals("default", BackgroundAudio.modeOf("No operations.\nDefault mode: foreground", "CONTROL_AUDIO"))
    }

    @Test
    fun anOlderAndroidIsLeftAlone() = assertNull(BackgroundAudio.modeOf("Error: Unknown operation string: CONTROL_AUDIO", "CONTROL_AUDIO"))
}
