package io.github.ezn24.droidcar.bt

import io.github.ezn24.droidcar.bt.LinkOrderPolicy.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test
    fun heyincarPreservesHfpAndWaitsForService() {
        val p = policy()
        p.linkUp(car)
        assertTrue(p.unproven(car))
        assertEquals(Step.Wait, p.nextHeyincar(car))
        time += LinkOrderPolicy.GRACE_MILLIS
        assertEquals(silent, p.nextHeyincar(car))
        p.fails()
        time += 15000
        assertEquals(Step.Wait, p.nextHeyincar(car))
        time += LinkOrderPolicy.REDIAL_MILLIS
        assertEquals(silent, p.nextHeyincar(car))
        p.fails()
        p.unpublished()
        time += 120000
        assertEquals(Step.Wait, p.nextHeyincar(car))
        for (order in listOf(LinkOrder.CAR_FIRST, LinkOrder.PHONE_FIRST, LinkOrder.PHONE_DIALS)) {
            stored[car] = order
            assertFalse(p.unproven(car))
        }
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
    fun cfMotoUsesOnlyTheBikePrefix() {
        assertTrue(LinkOrderPolicy.isCfMoto("CFMOTO-az8i9Y"))
        assertTrue(LinkOrderPolicy.isCfMoto("cfmoto-123"))
        assertFalse(LinkOrderPolicy.isCfMoto("Other-CFMOTO-123"))
        assertFalse(LinkOrderPolicy.isCfMoto(null))
    }

    @Test
    fun cfMotoNeverRestartsOrDropsProfilesEvenWithOldHistory() {
        stored[car] = LinkOrder.PHONE_FIRST
        val p = policy()
        time += 90_000
        assertEquals(Step.Wait, p.nextCfMoto(car))
        p.linkUp(car)
        time += 7_999
        assertEquals(Step.Wait, p.nextCfMoto(car))
        p.carCalled(car)
        p.hungUp(car, 124, 0, weSpokeFirst = false)
        time += 7_999
        assertEquals(Step.Wait, p.nextCfMoto(car))
        time++
        assertEquals(silentCaller, p.nextCfMoto(car))
        p.fails()
        time += 90_000
        assertEquals(Step.Wait, p.nextCfMoto(car))
        p.linkDown(car)
        p.linkUp(car)
        assertEquals(Step.Wait, p.nextCfMoto(car))
        time += 8_000
        assertEquals(silentCaller, p.nextCfMoto(car))
    }

    @Test
    fun heyincarCanDialAfterThePassiveWindowWithoutRepublishing() {
        for (name in listOf("Auto_Link-D34D", "Heyincar+", "smartBox", "Carlinkit", null)) {
            val p = policy()
            p.unpublished()
            if (AdapterMode.needsPhoneServices(true, name)) p.published()
            p.linkUp(car)
            time += 20_000
            p.started()
            val expected = if (name == "Auto_Link-D34D" || name == "Heyincar+") silent else Step.Wait
            assertEquals(name, expected, p.step())
        }
        assertTrue(AdapterMode.needsPhoneServices(false, null))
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
    fun theLinkGoingDownDuringARestartDoesNotForgetOurCall() {
        // RAV4, 2026-12-08: the disconnect arrived before the restart was reported, so the new link got 8 s of silence again
        val p = policy()
        p.linkUp(car)
        time += LinkOrderPolicy.GRACE_MILLIS
        assertEquals(silent, p.step())
        p.fails()
        time += LinkOrderPolicy.AFTER_DIAL_MILLIS
        assertEquals(Step.RestartBluetooth, p.step())
        p.unpublished()
        p.linkDown(car)
        time += 5_000
        p.published()
        p.restarted(car, ok = true)
        time += 1_500
        p.linkUp(car)
        assertEquals(silent, p.step())
    }

    @Test
    fun aCarThatWasJustPairedKeepsItsLink() {
        // Issue #3: an iDrive 6 dropped the link 1 s after our call, 9 s into the pairing
        val p = policy()
        p.pairing(car, true)
        p.linkUp(car)
        time += 30_000
        assertEquals("the code is being confirmed", Step.Wait, p.step())
        p.paired(car)
        time += LinkOrderPolicy.GRACE_MILLIS
        assertEquals(Step.Wait, p.step())
        time += LinkOrderPolicy.PAIRED_CALL_MILLIS
        assertEquals(silent, p.step())
        p.fails()
        time += LinkOrderPolicy.GRACE_MILLIS
        assertEquals("no restart now", Step.Wait, p.step())
        time += LinkOrderPolicy.PAIRED_MILLIS
        assertEquals(Step.RestartBluetooth, p.step())
    }

    @Test
    fun aLinkAfterPairingKeepsThePairingQuietTime() {
        val p = policy()
        p.linkUp(car)
        p.paired(car)
        time += LinkOrderPolicy.PAIRED_CALL_MILLIS
        assertEquals(silent, p.step())
        // The car took our call, then dropped the link before CarPlay started (issue #14)
        p.linked(car, carSpokeFirst = true, carDialled = false)
        time += 26_000
        p.dialEnded(car)
        time += LinkOrderPolicy.GRACE_MILLIS
        assertFalse(p.step() == Step.RestartBluetooth)
    }

    @Test
    fun aCarThatIsNotConnectedGetsTimeToConnectItself() {
        val p = policy()
        assertEquals(Step.Wait, p.step())
        time += LinkOrderPolicy.UNLINKED_GRACE_MILLIS - 1
        assertEquals(Step.Wait, p.step())
        time += 1
        assertEquals(silent, p.step())
        p.linkUp(car)
        p.fails()
        p.linkDown(car)
        time += LinkOrderPolicy.UNLINKED_GRACE_MILLIS
        assertEquals("not every few seconds", Step.Wait, p.step())
        time += LinkOrderPolicy.UNLINKED_DIAL_MILLIS
        assertEquals(silent, p.step())
    }

    @Test
    fun aCarThatStaysAwayIsDialledLessOften() {
        val p = policy()
        p.published()
        time += LinkOrderPolicy.UNLINKED_GRACE_MILLIS
        val gaps = ArrayList<Long>()
        var last = -1L
        while (time < 60 * 60_000L) {
            if (p.step() is Step.Dial) {
                p.dialEnded(car)
                if (last >= 0) gaps += time - last
                last = time
            }
            time += 1_000L
        }
        assertEquals(LinkOrderPolicy.UNLINKED_DIAL_MILLIS, gaps.first())
        assertEquals(LinkOrderPolicy.AWAY_LONG_DIAL_MILLIS, gaps.last())
        assertTrue(gaps.size < 35)
        // Its Bluetooth coming back starts the count again
        p.linkUp(car)
        p.linkDown(car)
        time += LinkOrderPolicy.UNLINKED_GRACE_MILLIS
        assertTrue(p.step() is Step.Dial)
        p.dialEnded(car)
        time += LinkOrderPolicy.UNLINKED_DIAL_MILLIS
        assertTrue(p.step() is Step.Dial)
    }

    @Test
    fun aPairingOurCallStartedEndsTheCalls() {
        // Issue #3: the iDrive 6 had deleted the phone, our call made Android pair from the phone
        val p = policy()
        assertEquals(Step.Wait, p.step())
        time += LinkOrderPolicy.UNLINKED_GRACE_MILLIS
        assertTrue(p.step() is Step.Dial)
        assertTrue(p.bondingStarted(car))
        assertEquals(LinkOrderPolicy.Advice.PAIR_FROM_CAR, p.takeAdvice(car))
        p.dialEnded(car)
        p.pairing(car, false)
        time += 3_600_000
        assertEquals("the car pairs and calls by itself", Step.Wait, p.step())
        p.linkUp(car)
        time += 60_000
        assertEquals(Step.Wait, p.step())
    }

    @Test
    fun bmwHeadUnitsAreNotDialledUntilTheyWorked() {
        assertTrue(LinkOrderPolicy.waitsForItsCall("BMW 83166", LinkOrder.UNKNOWN))
        assertTrue(LinkOrderPolicy.waitsForItsCall("bmw95238", LinkOrder.CAR_FIRST))
        assertFalse("our call worked there", LinkOrderPolicy.waitsForItsCall("BMW 83166", LinkOrder.PHONE_FIRST))
        assertFalse(LinkOrderPolicy.waitsForItsCall("CADILLAC_4911", LinkOrder.UNKNOWN))
        assertFalse(LinkOrderPolicy.waitsForItsCall("My BMW key", LinkOrder.UNKNOWN))
        assertFalse(LinkOrderPolicy.waitsForItsCall(null, LinkOrder.UNKNOWN))
    }

    @Test
    fun aPairingStartedElsewhereIsLeftAlone() {
        val p = policy()
        assertFalse(p.bondingStarted(car))
        assertNull(p.takeAdvice(car))
    }

    @Test
    fun aLinkTheCarOpensAsksTheDriverToWaitUnlessItWorkedBefore() {
        val p = policy()
        p.linkUp(car)
        assertEquals(LinkOrderPolicy.Advice.CAR_LINKED, p.takeAdvice(car))
        p.linkDown(car)
        p.linkUp(car)
        assertNull("once per connection", p.takeAdvice(car))
        stored[car] = LinkOrder.CAR_FIRST
        val q = policy()
        q.linkUp("11:22:33:44:55:66".let { car })
        assertNull(
            LinkOrderPolicy(now = { time }, load = { LinkOrder.CAR_FIRST }, save = { _, _ -> }).let {
                it.linkUp(car)
                it.takeAdvice(car)
            },
        )
    }

    @Test
    fun theDriverIsToldOnceToPairAgain() {
        shizuku = false
        val p = policy()
        p.linkSeen(car)
        time += LinkOrderPolicy.GRACE_MILLIS
        p.step()
        assertNull(p.takeAdvice(car))
        p.fails()
        time += LinkOrderPolicy.AFTER_DIAL_MILLIS
        assertEquals(oldWay, p.step())
        assertEquals(LinkOrderPolicy.Advice.PAIR_AGAIN, p.takeAdvice(car))
        assertNull(p.takeAdvice(car))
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

    private val silentCaller = Step.Dial(LinkOrderPolicy.LISTEN_CAR_FIRST_MILLIS, dropProfiles = false)

    private fun LinkOrderPolicy.callsAndHangsUp() {
        published()
        time += 1_000
        linkUp(car)
        // The "wait, don't cancel" hint of a link the car opened
        takeAdvice(car)
        time += 800
        carCalled(car)
        assertFalse(hungUp(car, 108, 0, weSpokeFirst = false))
    }

    @Test
    fun aCarThatCallsAndHangsUpGetsFewNewLinksAndKeepsItsProfiles() {
        val p = policy()
        p.callsAndHangsUp()
        assertEquals("it may call again on this link", Step.Wait, p.step())
        repeat(LinkOrderPolicy.MAX_RESTARTS) {
            time += LinkOrderPolicy.RENEW_AFTER_MILLIS
            assertEquals(Step.RestartBluetooth, p.step())
            assertNull(p.takeAdvice(car))
            p.restarted(car, ok = true)
            p.callsAndHangsUp()
        }
        assertEquals(LinkOrder.CAR_FIRST_GUESS, stored[car])
        time += LinkOrderPolicy.RENEW_AFTER_MILLIS
        val fallbackAt = time
        assertEquals("no third restart", silentCaller, p.step())
        assertEquals(LinkOrderPolicy.Advice.RESTART_CAR, p.takeAdvice(car))
        p.fails()
        // Issue #1: after the first fallback dial, the next tick used to dial again after only 3 s.
        time += LinkOrderPolicy.AFTER_DIAL_MILLIS
        assertEquals(Step.Wait, p.step())
        time = fallbackAt + LinkOrderPolicy.CALLER_REDIAL_MILLIS - 1
        assertEquals(Step.Wait, p.step())
        time++
        assertEquals("never the old way", silentCaller, p.step())
        assertNull(p.takeAdvice(car))
    }

    @Test
    fun aSecondCallOnTheSameLinkDelaysTheNewOne() {
        // First pairing of an iPhone: eight calls within 20 s before the one that worked
        val p = policy()
        p.callsAndHangsUp()
        time += LinkOrderPolicy.RENEW_AFTER_MILLIS - 1_000
        p.carCalled(car)
        p.hungUp(car, 60, 0, weSpokeFirst = false)
        time += 2_000
        assertEquals(Step.Wait, p.step())
    }

    @Test
    fun aFreshPairingIsNotCutByARestart() {
        // Issue #1: the pairing was gone after Bluetooth restarted 20 s into it
        val p = policy()
        p.paired(car)
        p.callsAndHangsUp()
        time += LinkOrderPolicy.RENEW_AFTER_MILLIS
        assertEquals(Step.Wait, p.step())
    }

    @Test
    fun aCallerThatStaysQuietOnANewLinkIsCalled() {
        val p = policy()
        p.callsAndHangsUp()
        time += LinkOrderPolicy.RENEW_AFTER_MILLIS
        assertEquals(Step.RestartBluetooth, p.step())
        p.restarted(car, ok = true)
        p.published()
        p.linkUp(car)
        assertEquals(Step.Wait, p.step())
        time += LinkOrderPolicy.GRACE_MILLIS
        assertEquals(silentCaller, p.step())
    }

    @Test
    fun aCallEndsTheOldWay() {
        shizuku = false
        val p = policy()
        p.linkSeen(car)
        time += LinkOrderPolicy.GRACE_MILLIS
        assertEquals(silent, p.step())
        p.fails()
        time += LinkOrderPolicy.AFTER_DIAL_MILLIS
        assertEquals(oldWay, p.step())
        p.callsAndHangsUp()
        assertEquals(Step.Wait, p.step())
    }

    @Test
    fun withoutShizukuACallerIsOnlyCalled() {
        shizuku = false
        val p = policy()
        p.callsAndHangsUp()
        assertEquals(Step.Wait, p.step())
        time += LinkOrderPolicy.RENEW_AFTER_MILLIS
        assertEquals(silentCaller, p.step())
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

    /** fw867/hypercar#428, 2026-12-21 16:28: refused at 0.6, 3.7, 11.5, 14.7 and 23 s, got through at 36 s, three links. */
    @Test
    fun aVolkswagenIsCalledUntilItLetsThePhoneIn() {
        stored[car] = LinkOrder.PHONE_DIALS
        val p =
            LinkOrderPolicy({ time }, { stored[it] ?: LinkOrder.UNKNOWN }, { a, o -> stored[a] = o }, patient = { true }).also {
                it.started()
                it.published()
            }
        val patient = Step.Dial(LinkOrderPolicy.LISTEN_CAR_FIRST_MILLIS, dropProfiles = false)
        val first = time
        var calls = 0
        repeat(4) {
            p.linkUp(car)
            repeat(2) {
                assertEquals("call ${++calls}", patient, p.step())
                p.fails()
                assertEquals("not at once again", Step.Wait, p.step())
                time += LinkOrderPolicy.PATIENT_CALL_MILLIS
            }
            p.linkDown(car)
            time += 5_000
            assertEquals("the car comes back by itself", Step.Wait, p.step())
        }
        assertTrue(time - first > 36_000)
        assertEquals(LinkOrderPolicy.Advice.CAR_LINKED, p.takeAdvice(car))
        // Bluetooth is restarted once, and only after two minutes
        time = first + LinkOrderPolicy.PATIENT_RESTART_MILLIS + 1
        p.linkUp(car)
        assertEquals(Step.RestartBluetooth, p.step())
        p.restarted(car, true)
        p.linkUp(car)
        assertEquals(patient, p.step())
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
