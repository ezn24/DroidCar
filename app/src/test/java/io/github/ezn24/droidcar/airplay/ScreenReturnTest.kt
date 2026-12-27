package io.github.ezn24.droidcar.airplay

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenReturnTest {
    @Test
    fun volkswagenGroupUnitsAreNotAskedForExtraSoundStreams() {
        assertEquals(false, TunnelPolicy.ownSoundStreams("Volkswagen VW3263_"))
        assertEquals(false, TunnelPolicy.ownSoundStreams("AUDI MMI DELPHI"))
        assertEquals(true, TunnelPolicy.ownSoundStreams("BMW MGU-35-P"))
    }
}
