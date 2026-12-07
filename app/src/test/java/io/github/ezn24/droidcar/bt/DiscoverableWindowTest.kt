package io.github.ezn24.droidcar.bt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverableWindowTest {
    private val window = DiscoverableWindow()

    @Test
    fun staysClosedUntilAConnectionIsStarted() {
        assertFalse(window.open(1_000L, waiting = true))
    }

    @Test
    fun closesWithTheCarOrAfterTenMinutes() {
        window.started(1_000L)
        assertTrue(window.open(1_000L, waiting = true))
        assertFalse(window.open(2_000L, waiting = false))
        assertTrue(window.open(1_000L + DiscoverableWindow.START_MILLIS - 1, waiting = true))
        assertFalse(window.open(1_000L + DiscoverableWindow.START_MILLIS, waiting = true))
    }

    @Test
    fun theCarsBluetoothOpensItAgainForAMinute() {
        window.started(0L)
        val later = DiscoverableWindow.START_MILLIS + 5_000L
        window.linkUp(later)
        assertTrue(window.open(later + DiscoverableWindow.LINK_MILLIS - 1, waiting = true))
        assertFalse(window.open(later + DiscoverableWindow.LINK_MILLIS, waiting = true))
    }

    @Test
    fun aLinkDoesNotShortenTheFirstWindow() {
        window.started(0L)
        window.linkUp(1_000L)
        assertTrue(window.open(DiscoverableWindow.START_MILLIS - 1, waiting = true))
    }
}
