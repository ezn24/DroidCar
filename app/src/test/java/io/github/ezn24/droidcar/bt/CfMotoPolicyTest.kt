package io.github.ezn24.droidcar.bt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CfMotoPolicyTest {
    @Test
    fun bikeNetworkNeedsInterfaceAndRoutableLocalAddress() {
        val v4 = java.net.InetAddress.getByName("192.168.0.1")
        assertFalse(CfMotoPolicy.usableLink(null, listOf(v4)))
        assertFalse(CfMotoPolicy.usableLink("wlan0", emptyList()))
        assertFalse(CfMotoPolicy.usableLink("wlan0", listOf(java.net.InetAddress.getByName("127.0.0.1"))))
        assertTrue(CfMotoPolicy.usableLink("wlan1", listOf(java.net.InetAddress.getByName("fe80::1"))))
        assertTrue(CfMotoPolicy.usableLink("wlan0", listOf(v4)))
    }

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
    fun scopedHotspotRequiresBothIdentityAndSsid() {
        assertTrue(CfMotoPolicy.scopedHotspot(true, bike))
        assertFalse(CfMotoPolicy.scopedHotspot(false, bike))
        assertFalse(CfMotoPolicy.scopedHotspot(true, null))
        assertFalse(CfMotoPolicy.scopedHotspot(true, "MyCFMOTO-1"))
        assertFalse(CfMotoPolicy.scopedHotspot(true, "BMW-1"))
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
    fun eventLossRequiresAnEncryptedBikeSessionAndNetworkEvidence() {
        assertTrue(CfMotoPolicy.lostDuringEvent(bike, true, "socket failed: ENONET") { false })
        assertTrue(CfMotoPolicy.lostDuringEvent(bike, true, "aborted") { true })
        assertFalse(CfMotoPolicy.lostDuringEvent(bike, true, "ECONNREFUSED") { false })
        assertFalse(CfMotoPolicy.lostDuringEvent(bike, true, null) { true })
        assertFalse(CfMotoPolicy.lostDuringEvent(bike, false, "ENONET") { true })
        for (other in listOf("BMW", "CARLINK_123", "smartBox", "FA85", "MyCFMOTO-1")) {
            assertFalse(CfMotoPolicy.lostDuringEvent(other, true, "ENONET") { error("unexpected probe") })
            assertFalse(CfMotoPolicy.retryEvent(other, other, true, false))
        }
    }

    @Test
    fun retryRequiresTheSameActiveBikeAndCannotRepeat() {
        assertTrue(CfMotoPolicy.retryEvent(bike, bike, true, false))
        assertFalse(CfMotoPolicy.retryEvent(bike, bike, true, true))
        assertFalse(CfMotoPolicy.retryEvent(bike, bike, false, false))
        assertFalse(CfMotoPolicy.retryEvent(bike, "CFMOTO-2", true, false))
    }

    @Test
    fun parcelledLossClearsOnlyTheMatchingNetworkOnce() {
        data class Handle(
            val id: Int,
        )
        val bound =
            java.util.concurrent.atomic
                .AtomicReference<Handle?>(Handle(152))
        assertFalse(CfMotoPolicy.claimLostNetwork(bound, Handle(151)))
        assertTrue(CfMotoPolicy.claimLostNetwork(bound, Handle(152)))
        assertFalse(CfMotoPolicy.claimLostNetwork(bound, Handle(152)))
    }

    @Test
    fun rebindOnlyOnceForTheBikeOnNetworkLoss() {
        assertTrue(CfMotoPolicy.shouldRebind(bike, "socket failed: ENONET", false))
        assertFalse(CfMotoPolicy.shouldRebind(bike, "ENONET", true))
        assertFalse(CfMotoPolicy.shouldRebind(bike, "ETIMEDOUT", false))
        assertFalse(CfMotoPolicy.shouldRebind("smartBox", "ENONET", false))
    }
}
