package io.github.ezn24.droidcar.airplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarScreenRequestTest {
    @Test
    fun theThreeKeysOfACar() {
        assertEquals(CarScreenRequest.MAP, CarScreenRequest.of("maps:", box = false))
        assertEquals(CarScreenRequest.MUSIC, CarScreenRequest.of("nowplaying:", box = false))
        assertEquals(CarScreenRequest.PHONE, CarScreenRequest.of("mobilephone:", box = false))
    }

    /** The Jetour's and the BMW G01's CarPlay key: an empty url, or none. */
    @Test
    fun theCarPlayKeyItselfOpensNothing() {
        for (url in listOf("", null, "maps:/car/instrumentcluster/map")) assertNull(CarScreenRequest.of(url, box = false))
    }

    @Test
    fun aBoxComingBackIsNoMusicKey() {
        assertNull(CarScreenRequest.of("nowplaying:", box = true))
        assertEquals(CarScreenRequest.PHONE, CarScreenRequest.of("mobilephone:", box = true))
    }
}
