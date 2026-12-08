package io.github.ezn24.droidcar.nav

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LaneMessageGateTest {
    @Test
    fun lanesOnlyForCarsThatListThem() {
        // VW Tiguan L, issue #2: route and maneuver updates, no lane message
        assertFalse(CarRouteGuidance.acceptsLanes(setOf(0x5201, 0x5202, 0x5001)))
        assertTrue(CarRouteGuidance.acceptsLanes(setOf(0x5201, 0x5202, 0x5204)))
        assertTrue(CarRouteGuidance.acceptsLanes(null))
        assertTrue(CarRouteGuidance.acceptsLanes(emptySet()))
    }
}
