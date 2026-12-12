package io.github.ezn24.droidcar.bt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CfMotoPolicyTest {
    private val bike = "CFMOTO-474862"

    @Test
    fun earlyAvailabilityRequiresTheVehicleAndBothMessageIds() {
        val vehicle = "Vehicle\u0000CFMOTO_BT\u0000".toByteArray()
        assertTrue(CfMotoPolicy.earlyAvailability("FA85", vehicle, true, true))
        assertFalse(CfMotoPolicy.earlyAvailability("FA85", null, true, true))
        assertFalse(CfMotoPolicy.earlyAvailability("FA85", "Other".toByteArray(), true, true))
        assertFalse(CfMotoPolicy.earlyAvailability("FA86", vehicle, true, true))
        assertFalse(CfMotoPolicy.earlyAvailability("FA85", vehicle, false, true))
        assertFalse(CfMotoPolicy.earlyAvailability("FA85", vehicle, true, false))
    }

    @Test
    fun onlyKeepAnEncryptedActiveBikeHandoff() {
        assertTrue(CfMotoPolicy.keepHandoff(bike, true, false))
        assertFalse(CfMotoPolicy.keepHandoff(bike, false, false))
        assertFalse(CfMotoPolicy.keepHandoff(bike, true, true))
        assertFalse(CfMotoPolicy.keepHandoff("smartBox", true, false))
    }

    @Test
    fun checkOnlyTheBikeNetwork() {
        assertFalse(CfMotoPolicy.canReuse(bike) { false })
        assertTrue(CfMotoPolicy.canReuse(bike) { true })
        assertTrue(CfMotoPolicy.canReuse("CARLINK_12345678C") { error("unexpected probe") })
    }

    @Test
    fun rebindOnlyOnceForTheBikeOnNetworkLoss() {
        assertTrue(CfMotoPolicy.shouldRebind(bike, "socket failed: ENONET", false))
        assertFalse(CfMotoPolicy.shouldRebind(bike, "ENONET", true))
        assertFalse(CfMotoPolicy.shouldRebind(bike, "ETIMEDOUT", false))
        assertFalse(CfMotoPolicy.shouldRebind("smartBox", "ENONET", false))
    }
}
