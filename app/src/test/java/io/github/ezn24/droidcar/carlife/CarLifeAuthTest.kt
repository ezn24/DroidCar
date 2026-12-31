/*
 * Ported from FT (https://github.com/OneAboveAll1964/ft-app), Copyright 2026 OneAboveAll1964,
 * licensed under the Apache License, Version 2.0; see NOTICE. Modified for DroidCar.
 */
package io.github.ezn24.droidcar.carlife

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeAuthTest {
    @Test fun answersTheTwoPointZeroCheckLikeBaidusApp() {
        assertEquals(
            "2fce147802726d1aeae532116434339d",
            CarLifeAuth.answer("2.0;2026-10-14-12-01-33", "HUAWEI", "ADY-LX9", "31"),
        )
    }

    @Test fun otherFormsAreNotAnswered() {
        for (random in listOf("", "1", "2.0;", "1.0;2026-12-03-12-06-19", "txGaIEnzYVCaFOEArS9O_0")) {
            assertNull(random, CarLifeAuth.answer(random, "a", "b", "31"))
        }
    }

    @Test fun onlyTheTokenRightAfterTheVersionCounts() {
        assertEquals(CarLifeAuth.answer("2.0;b", "a", "", ""), CarLifeAuth.answer("2.0;b;c", "a", "", ""))
    }

    @Test fun aFeatureListWithoutEncryptionStopsTheProbe() {
        assertTrue(CarLifeAuth.mayProbeEncryption(emptyMap()))
        assertFalse(CarLifeAuth.mayProbeEncryption(mapOf("VOICE_WAKEUP" to 1)))
    }
}
