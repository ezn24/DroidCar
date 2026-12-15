package io.github.ezn24.droidcar

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenLatencyTest {
    @Test
    fun onlyFa85MainScreenChanges() {
        for (profile in HeadUnitProfile.entries) {
            assertEquals(25L, profile.screenLatencyMs(true))
            assertEquals(if (profile == HeadUnitProfile.CFMOTO_FA85) 100L else 25L, profile.screenLatencyMs(false))
        }
    }
}
