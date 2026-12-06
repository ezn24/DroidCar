package io.github.ezn24.droidcar.carapp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime

class CarNightTest {
    private fun utc(text: String) = ZonedDateTime.parse(text).toInstant().toEpochMilli()

    @Test
    fun taipeiNoonIsDayAndMidnightIsNight() {
        // Taipei, UTC+8
        assertFalse(CarNight.isNight(25.03, 121.56, utc("2026-12-06T04:00:00Z"), null))
        assertTrue(CarNight.isNight(25.03, 121.56, utc("2026-12-06T16:00:00Z"), null))
    }

    @Test
    fun sunsetInTaipeiInDecemberIsAroundFive() {
        // Sunset in Taipei on 6 Dec is about 17:05 local (09:05 UTC)
        assertTrue(CarNight.sunElevation(25.03, 121.56, utc("2026-12-06T08:45:00Z")) > 0)
        assertTrue(CarNight.sunElevation(25.03, 121.56, utc("2026-12-06T09:25:00Z")) < -1)
    }

    @Test
    fun hysteresisKeepsNightUntilTheSunIsUp() {
        // Elevation between -1 and 0: stays whatever it was
        var t = utc("2026-12-05T22:00:00Z")
        while (CarNight.sunElevation(25.03, 121.56, t) !in -1.0..0.0) t += 30_000
        assertTrue(CarNight.isNight(25.03, 121.56, t, previous = true))
        assertFalse(CarNight.isNight(25.03, 121.56, t, previous = false))
    }
}
