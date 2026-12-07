package io.github.ezn24.droidcar.bt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkOrderPolicyTest {
    private val car = "AA:BB:CC:00:11:22"
    private val stored = HashMap<String, LinkOrder>()
    private var time = 1_000L

    private fun policy() = LinkOrderPolicy(now = { time }, load = { stored[it] ?: LinkOrder.UNKNOWN }, save = { a, o -> stored[a] = o })

    @Test
    fun oneSilentHangUpTurnsAnUnknownCarAround() {
        val p = policy()
        assertTrue(p.hungUp(car, 120, 0, weSpokeFirst = true))
        assertEquals(LinkOrder.CAR_FIRST, p.order(car.lowercase()))
        assertEquals("survives a restart", LinkOrder.CAR_FIRST, policy().order(car))
    }

    @Test
    fun hangUpsThatProveNothingAreIgnored() {
        val p = policy()
        assertFalse(p.hungUp(car, 120, 40, weSpokeFirst = true))
        assertFalse(p.hungUp(car, 15_000, 0, weSpokeFirst = true))
        assertFalse(p.hungUp(car, 120, 0, weSpokeFirst = false))
        assertEquals(LinkOrder.UNKNOWN, p.order(car))
    }

    @Test
    fun aCarThatWorkedTheOldWayNeedsThreeAndIsNotRewritten() {
        stored[car] = LinkOrder.PHONE_FIRST
        val p = policy()
        assertFalse(p.hungUp(car, 100, 0, true))
        assertFalse(p.hungUp(car, 100, 0, true))
        assertTrue(p.hungUp(car, 100, 0, true))
        assertEquals(LinkOrder.CAR_FIRST, p.order(car))
        assertEquals(LinkOrder.PHONE_FIRST, stored[car])
        repeat(20) { assertFalse(policy().refused(car, 100)) }
    }

    @Test
    fun aWrongGuessIsGivenUpWhenTheCarNeverDials() {
        val p = policy()
        p.hungUp(car, 100, 0, true)
        repeat(50) { assertFalse("a car that is away proves nothing", p.refused(car, 5_200)) }
        repeat(LinkOrderPolicy.GUESS_DIALS - 1) { assertFalse(p.refused(car, 100)) }
        assertTrue(p.refused(car, 100))
        assertEquals(LinkOrder.UNKNOWN, p.order(car))
    }

    @Test
    fun aProvenCarFirstCarStaysThatWay() {
        policy().linked(car, carSpokeFirst = true)
        val p = policy()
        repeat(50) { assertFalse(p.refused(car, 100)) }
        assertEquals(LinkOrder.CAR_FIRST, p.order(car))
    }

    @Test
    fun repeatedRefusalsGiveTheCarATurnThenReturn() {
        val p = policy()
        repeat(LinkOrderPolicy.REFUSALS_TO_WAIT - 1) { assertFalse(p.refused(car, 80)) }
        assertTrue(p.refused(car, 80))
        assertEquals(LinkOrder.CAR_FIRST, p.order(car))
        repeat(LinkOrderPolicy.CAR_FIRST_DIALS - 1) { assertFalse(p.refused(car, 80)) }
        assertTrue(p.refused(car, 80))
        assertEquals(LinkOrder.UNKNOWN, p.order(car))
    }

    @Test
    fun carFirstCarsAreDialledRarely() {
        policy().linked(car, carSpokeFirst = true)
        val p = policy()
        assertFalse(p.mayDialCarFirst(car))
        time += LinkOrderPolicy.GRACE_MILLIS
        assertTrue(p.mayDialCarFirst(car))
        time += 3_000
        assertFalse(p.mayDialCarFirst(car))
        time += LinkOrderPolicy.REDIAL_MILLIS
        p.carAppeared()
        assertFalse("just came up: its turn first", p.mayDialCarFirst(car))
    }
}
