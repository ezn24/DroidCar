package io.github.ezn24.droidcar.media

import org.junit.Assert.assertEquals
import org.junit.Test

class CardSessionTest {
    private val pkgs = listOf("com.google.android.youtube", "com.spotify.music")

    @Test
    fun aPlayingSessionAlwaysWins() {
        assertEquals(0, cardSessionIndex(pkgs, listOf(true, false), listOf(true, true), "com.spotify.music"))
    }

    @Test
    fun aPausedVideoDoesNotReplaceTheDefaultMusicApp() {
        // YouTube paused (most recent), Spotify paused too: the default wins
        assertEquals(1, cardSessionIndex(pkgs, listOf(false, false), listOf(true, true), "com.spotify.music"))
        // Spotify has no session yet: show nothing rather than YouTube
        assertEquals(-1, cardSessionIndex(pkgs.take(1), listOf(false), listOf(true), "com.spotify.music"))
    }

    @Test
    fun withoutADefaultTheMostRecentStays() {
        assertEquals(0, cardSessionIndex(pkgs, listOf(false, false), listOf(true, true), null))
    }
}
