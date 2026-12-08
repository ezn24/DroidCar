package io.github.ezn24.droidcar.bt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoCandidatesTest {
    private fun pick(
        cars: List<String>,
        linked: Set<String> = emptySet(),
        known: Set<String> = emptySet(),
    ) = AutoCandidates.pick(cars, { it in linked }, { it in known })

    @Test
    fun theConnectedCarIsTheOnlyOneTried() {
        // Issue #3: seven absent devices were called before the BMW that was connected
        assertEquals(listOf("bmw"), pick(listOf("chevrolet", "elantra", "bmw"), linked = setOf("bmw"), known = setOf("elantra")))
    }

    @Test
    fun absentUnknownCarsAreNotCalledInTurn() {
        assertEquals(listOf("audi"), pick(listOf("audi", "elantra"), known = setOf("audi")))
        assertEquals(listOf("bmw"), pick(listOf("bmw")))
        assertEquals(emptyList<String>(), pick(listOf("bmw", "elantra")))
    }

    @Test
    fun earphonesAreNoCars() {
        assertTrue(AutoCandidates.isPersonal(0x0400, 0x0404))
        assertTrue(AutoCandidates.isPersonal(0x0400, 0x0418))
        assertTrue(AutoCandidates.isPersonal(0x0700, 0x0704))
        assertFalse("hands-free, what most head units report", AutoCandidates.isPersonal(0x0400, 0x0408))
        assertFalse("car audio", AutoCandidates.isPersonal(0x0400, 0x0420))
        assertFalse(AutoCandidates.isPersonal(null, null))
    }
}
