package io.github.ezn24.droidcar.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class DefaultMusicPrefsTest {
    private fun first(
        active: String?,
        playing: Boolean,
        chosen: String?,
        last: String?,
    ) = DefaultMusicPrefs.order(active, playing, chosen, last).first()

    @Test
    fun playingAppThenChoiceThenLastUsed() {
        assertEquals("a", first("a", true, "chosen", "last"))
        assertEquals("chosen", first("a", false, "chosen", "last"))
        assertEquals("a", first("a", false, null, "last"))
        assertEquals("last", first(null, false, null, "last"))
        assertEquals("com.spotify.music", first(null, false, null, null))
    }
}
