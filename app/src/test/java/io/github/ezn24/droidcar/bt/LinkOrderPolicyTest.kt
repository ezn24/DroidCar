package io.github.ezn24.droidcar.bt

import io.github.ezn24.droidcar.bt.LinkOrderPolicy.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkOrderPolicyTest {
    private val car = "AA:BB:CC:00:11:22"
    private val stored = HashMap<String, LinkOrder>()
    private var time = 1_000_000L
    private var shizuku = true

    private fun policy() =
        LinkOrderPolicy(now = { time }, load = { stored[it] ?: LinkOrder.UNKNOWN }, save = { a, o -> stored[a] = o })
            .also {
                it.started()
                it.published()
            }

    private fun LinkOrderPolicy.step() = next(car) { shizuku }

    private val oldWay = Step.Dial(0L, dropProfiles = true)
    private val silent = Step.Dial(LinkOrderPolicy.LISTEN_DIAL_MILLIS, dropProfiles = false)

    /** Dial that is refused or hung up. */
    private fun LinkOrderPolicy.fails() {
        time += 100
        dialEnded(car)
    }

    @Test
    fun aFreshLinkIsLeftToTheCar() {
        // CFMOTO that worked: services up 22 s before the link, the bike called 2.7 s after it
        val p = policy()
        time += 4_000
        assertEquals(Step.Wait, p.step())
        p.linkUp(car)
        time += 2_700
        assertEquals(Step.Wait, p.step())
        p.carCalled(car)
        p.linked(car, carSpokeFirst = true, carDialled = true)
        assertEquals(LinkOrder.CAR_FIRST, stored[car])
    }

    @Test
    fun aLinkOlderThanOurServiceIsRenewedInsteadOfTouched() {
        // Issue #1: the bike was connected 6 s before the service existed and never called
        val p = LinkOrderPolicy(now = { time }, load = { stored[it] ?: LinkOrder.UNKNOWN }, save = { a, o -> stored[a] = o })
        p.linkUp(car)
        time += 6_000
        p.started()
        p.published()
        assertEquals(Step.Wait, p.step())
        time += LinkOrderPolicy.GRACE_MILLIS
        assertEquals(Step.RestartBluetooth, p.step())
        p.unpublished()
        p.restarted(car, ok = true)
        assertEquals(Step.Wait, p.step())
        p.published()
        time += 2_000
        p.linkUp(car)
        time += 3_000
        assertEquals("the new link belongs to the car", Step.Wait, p.step())
    }

    @Test
    fun theWholeLadderOfACarThatNeverCalls() {
        val p = policy()
        p.linkUp(car)
        time += LinkOrderPolicy.GRACE_MILLIS
        assertEquals(silent, p.step())
        p.fails()
        assertEquals(Step.Wait, p.step())
        time += LinkOrderPolicy.AFTER_DIAL_MILLIS
        assertEquals(Step.RestartBluetooth, p.step())
        p.restarted(car, ok = true)
        p.published()
        time += 2_000
        p.linkUp(car)
        assertEquals("Wildlander: called on the fresh link, it speaks first", silent, p.step())
        p.fails()
        time += LinkOrderPolicy.GRACE_MILLIS
        assertEquals(Step.RestartBluetooth, p.step())
        p.restarted(car, ok = true)
        p.published()
        p.linkUp(car)
        assertEquals(silent, p.step())
        p.fails()
        time += LinkOrderPolicy.GRACE_MILLIS
        assertEquals("Audi: profiles dropped, we speak", oldWay, p.step())
        time += 60_000
        assertEquals(oldWay, p.step())
        time += 31_000
        assertEquals("then the car gets another turn", Step.Wait, p.step())
    }

    @Test
    fun withoutShizukuTheOldWayComesSoon() {
        shizuku = false
        val p = policy()
        p.linkSeen(car)
        time += LinkOrderPolicy.GRACE_MILLIS
        assertEquals(silent, p.step())
        p.fails()
        time += LinkOrderPolicy.AFTER_DIAL_MILLIS
        assertEquals(oldWay, p.step())
    }

    @Test
    fun aFailedRestartIsNotRepeated() {
        val p = policy()
        p.linkSeen(car)
        time += LinkOrderPolicy.GRACE_MILLIS
        assertEquals(Step.RestartBluetooth, p.step())
        p.restarted(car, ok = false)
        assertEquals(silent, p.step())
    }

    @Test
    fun aCarThatCallsAndHangsUpGetsAFreshLinkAndPatience() {
        val p = policy()
        p.linkUp(car)
        time += 800
        p.carCalled(car)
        assertFalse(p.hungUp(car, 108, 0, weSpokeFirst = false))
        assertEquals("it may call again", Step.Wait, p.step())
        repeat(LinkOrderPolicy.MAX_RESTARTS) {
            time += LinkOrderPolicy.GRACE_MILLIS
            assertEquals(Step.RestartBluetooth, p.step())
            p.restarted(car, ok = true)
            p.published()
            p.linkUp(car)
            assertEquals(Step.Wait, p.step())
        }
        time += LinkOrderPolicy.GRACE_MILLIS
        assertEquals("never the old way yet", Step.Dial(LinkOrderPolicy.LISTEN_CAR_FIRST_MILLIS, false), p.step())
        assertEquals(LinkOrder.CAR_FIRST_GUESS, stored[car])
        p.dialEnded(car)
        time += LinkOrderPolicy.CALLER_PATIENCE_MILLIS
        assertEquals("a wrong guess is given up", oldWay, p.step())
        assertEquals(LinkOrder.UNKNOWN, stored[car])
    }

    @Test
    fun carsThatWorkKeepTheirWay() {
        stored[car] = LinkOrder.PHONE_FIRST
        val p = policy()
        assertEquals(oldWay, p.step())
        p.linkUp(car)
        assertEquals(oldWay, p.step())
        assertFalse(p.hungUp(car, 100, 0, true))
        assertFalse(p.hungUp(car, 100, 0, true))
        assertTrue(p.hungUp(car, 100, 0, true))
        assertEquals(Step.Wait, p.step())
        assertEquals("only for this process", LinkOrder.PHONE_FIRST, stored[car])
        assertEquals(oldWay, policy().step())
    }

    @Test
    fun aCarThatAnsweredOurCallIsCalledAtOnce() {
        policy().linked(car, carSpokeFirst = true, carDialled = false)
        assertEquals(LinkOrder.PHONE_DIALS, stored[car])
        val p = policy()
        assertEquals(Step.Wait, p.step())
        p.linkUp(car)
        assertEquals(silent, p.step())
        policy().linked(car, carSpokeFirst = false, carDialled = false)
        assertEquals(LinkOrder.PHONE_FIRST, stored[car])
    }

    @Test
    fun onlyASilentHangUpAfterTheOldWayGivesTheCarATurn() {
        shizuku = false
        val p = policy()
        p.linkSeen(car)
        time += LinkOrderPolicy.GRACE_MILLIS
        assertEquals(silent, p.step())
        assertFalse(p.hungUp(car, 100, 0, weSpokeFirst = true))
        p.fails()
        time += LinkOrderPolicy.AFTER_DIAL_MILLIS
        assertEquals(oldWay, p.step())
        assertFalse(p.hungUp(car, 100, 40, weSpokeFirst = true))
        assertFalse(p.hungUp(car, 15_000, 0, weSpokeFirst = true))
        assertTrue(p.hungUp(car, 100, 0, weSpokeFirst = true))
    }

    @Test
    fun nothingHappensBeforeTheServiceIsUp() {
        val p = LinkOrderPolicy(now = { time }, load = { LinkOrder.UNKNOWN }, save = { _, _ -> })
        p.linkUp(car)
        time += 60_000
        assertEquals(Step.Wait, p.step())
    }
}
