package io.github.ezn24.droidcar.airplay

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenReturnTest {
    @Test
    fun boxesAndTheBmwGetTheVideoConfigAgain() {
        assertEquals(true, StreamOrder.configOnReturn("Magic Tec. Magic-Car-Link-1.00"))
        assertEquals(true, StreamOrder.configOnReturn("BMW MGU-35-P"))
        assertEquals(false, StreamOrder.configOnReturn("Volkswagen VW3263_"))
        assertEquals(false, StreamOrder.oneRecord("BMW MGU-35-P"))
    }

    @Test
    fun volkswagenGroupUnitsAreNotAskedForExtraSoundStreams() {
        assertEquals(false, TunnelPolicy.ownSoundStreams("Volkswagen VW3263_"))
        assertEquals(false, TunnelPolicy.ownSoundStreams("AUDI MMI DELPHI"))
        assertEquals(true, TunnelPolicy.ownSoundStreams("BMW MGU-35-P"))
    }
}
