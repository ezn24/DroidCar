package io.github.ezn24.droidcar.carapp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnErrorScreenTest {
    @Test
    fun onlyThePatchedMapsErrorScreenCounts() {
        assertTrue(TemplateQuirks.isOwnErrorScreen("morphe-maps-error"))
        assertFalse(TemplateQuirks.isOwnErrorScreen("morphe-maps-native"))
        assertFalse(TemplateQuirks.isOwnErrorScreen(null))
    }

    @Test
    fun aMapThatRanForAMinuteIsOpenedAgain() {
        // RAV4, 2026-12-09: up at 09:29:57, a search result picked at 09:30:54
        assertTrue(TemplateQuirks.brokeLater(57_000))
        assertFalse(TemplateQuirks.brokeLater(0))
        assertFalse(TemplateQuirks.brokeLater(1_500))
    }
}
