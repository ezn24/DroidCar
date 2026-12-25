package io.github.ezn24.droidcar.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiComeBackTest {
    private val back = WifiComeBack(most = 2, windowMs = 600_000)

    private fun ask(
        now: Long,
        lostAt: Long = now - 1_000,
        car: Boolean = true,
        wifi: Boolean = true,
        onCar: Boolean = false,
    ) = back.allow(now, lostAt, car, wifi, onCar)

    @Test
    fun onlyWhenThePhoneLeftAndTheCarDidNot() {
        assertFalse(ask(100_000, car = false))
        assertFalse(ask(100_000, wifi = false))
        assertFalse(ask(100_000, onCar = true))
        assertFalse(ask(100_000, lostAt = 0))
        assertFalse(ask(100_000, lostAt = 50_000))
        assertTrue(ask(100_000))
    }

    @Test
    fun aHotspotThatKeepsFailingIsGivenUp() {
        assertTrue(ask(100_000))
        assertTrue(ask(200_000))
        assertFalse(ask(300_000))
        assertTrue(ask(701_000))
    }

    @Test
    fun aDropByTheSystemIsToldFromAChoice() {
        val line =
            "12-25 08:13:28.466 FRAMEWORK_DISCONNECT reason=DISCONNECT_NETWORK_PERMANENT_DISABLED lastRssi=-24 screenOn=true"

        fun at(
            minute: Int,
            second: Int,
        ) = java.time.LocalDateTime.of(2026, 12, 25, 8, minute, second)
        assertTrue(WifiForcedOff.recent(line, at(13, 32)))
        assertFalse(WifiForcedOff.recent(line, at(26, 46)))
        assertFalse(WifiForcedOff.recent(line.replace("DISCONNECT_NETWORK_PERMANENT_DISABLED", "DISCONNECT_GENERIC"), at(13, 32)))
        assertFalse(WifiForcedOff.recent("", at(13, 32)))
    }
}
