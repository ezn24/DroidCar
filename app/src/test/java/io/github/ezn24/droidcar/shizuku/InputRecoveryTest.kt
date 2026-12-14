package io.github.ezn24.droidcar.shizuku

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputRecoveryTest {
    @Test
    fun refreshOnlyOnRepeatedTimeoutsOrUserRequest() {
        assertFalse(refreshRegistration(0, false))
        assertFalse(refreshRegistration(1, false))
        assertFalse(refreshRegistration(2, false))
        assertTrue(refreshRegistration(3, false))
        assertFalse(refreshRegistration(4, false))
        assertTrue(refreshRegistration(6, false))
        assertTrue(refreshRegistration(0, true))
    }
}
