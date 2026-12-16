package io.github.ezn24.droidcar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarCompatibilityTest {
    @Test
    fun familyFromTheKnownCarsIdentity() {
        assertEquals(CarFamily.BMW_MGU, CarFamily.ofIdentity("BMW Group MGU-35-P"))
        assertEquals(CarFamily.VW, CarFamily.ofIdentity("Toppower VW4211_"))
        assertEquals(CarFamily.GM_A2, CarFamily.ofIdentity("General Motors A2LL"))
        assertEquals(CarFamily.OTHER, CarFamily.ofIdentity("DELPHI PORSCHE 5360"))
        assertEquals(CarFamily.OTHER, CarFamily.ofIdentity("ChairPlay"))
        assertEquals(CarFamily.OTHER, CarFamily.ofIdentity(""))
    }

    private val original = HeadUnitProfile.GENERIC
    private val control = CompatibilityFault.CONTROL
    private val decoder = CompatibilityFault.DECODER
    private val mgu = HeadUnitProfile.BMW_MGU_35_P

    @Test fun familiesAreBoundToPlatform() {
        assertEquals(CarFamily.BMW_MGU, CarFamily.of("BMW Group", "MGU-35-P2"))
        assertEquals(CarFamily.OTHER, CarFamily.of("BMW Group", "F20-NBTEvo-0716"))
        assertEquals(CarFamily.OTHER, CarFamily.of(null, "MGU-35-P"))
        assertEquals(CarFamily.OTHER, CarFamily.of("Audi", "MGU-35-P"))
        assertEquals(CarFamily.VW, CarFamily.of("Toppower", "vw4131_"))
        assertEquals(CarFamily.OTHER, CarFamily.of("Volkswagen", "VW41310"))
        assertEquals(CarFamily.GM_A2, CarFamily.of("General Motors", "A2XY"))
        assertEquals(CarFamily.OTHER, CarFamily.of("General Motors", "B2XY"))
    }

    @Test fun twoMatchingFaultsBeforeTrial() {
        val first = ProfileMemory().outcome(CarFamily.BMW_MGU, original, null, control)
        assertNull(first.pending)
        assertEquals(mgu, first.outcome(CarFamily.BMW_MGU, original, null, control).pending)
        assertNull(first.outcome(CarFamily.BMW_MGU, original, null, decoder).pending)
        assertEquals(original, first.outcome(CarFamily.BMW_MGU, original, null, null).good)
    }

    @Test fun confirmedOverrideOnlyFallsBackAfterRepeatedFaults() {
        val saved = ProfileMemory(good = mgu)
        val first = saved.outcome(CarFamily.BMW_MGU, original, mgu, control)
        assertEquals(mgu, first.good)
        assertEquals(saved, first.outcome(CarFamily.BMW_MGU, original, mgu, null))
        val fallback = first.outcome(CarFamily.BMW_MGU, original, mgu, control)
        assertNull(fallback.good)
        assertNull(fallback.candidate(CarFamily.BMW_MGU, original, control))
    }

    @Test
    fun protectsKnownCarsAndExactProfiles() {
        for (family in CarFamily.entries) {
            for (fault in CompatibilityFault.entries) {
                assertNull(ProfileMemory(good = original).candidate(family, original, fault))
                assertNull(ProfileMemory(failed = true).candidate(family, original, fault))
                assertNull(ProfileMemory().candidate(family, mgu, fault))
            }
        }
    }

    @Test fun scopeFaultsAndRevertFailedTrial() {
        val memory = ProfileMemory()
        assertEquals(HeadUnitProfile.VW4211, memory.candidate(CarFamily.VW, original, decoder))
        assertEquals(HeadUnitProfile.VW3260, memory.candidate(CarFamily.VW, original, CompatibilityFault.AUDIO))
        assertNull(memory.candidate(CarFamily.VW, original, control))
        assertEquals(HeadUnitProfile.CADILLAC_A2LL, memory.candidate(CarFamily.GM_A2, original, control))
        val saved = memory.outcome(CarFamily.VW, original, HeadUnitProfile.VW4211, null)
        val fallback = saved.outcome(CarFamily.VW, original, HeadUnitProfile.VW3260, decoder)
        assertEquals(HeadUnitProfile.VW4211, fallback.good)
        assertNull(fallback.pending)
        assertNull(fallback.candidate(CarFamily.VW, original, decoder))
    }
}
