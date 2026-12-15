package io.github.ezn24.droidcar.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardReturnTest {
    @Test
    fun onlyMoveOneActivePhoneRoute() {
        val tasks = mapOf(0 to mapOf("maps" to listOf("42"), "other" to listOf("8", "9")))
        assertEquals("42", phoneRouteTask(tasks, "maps", true))
        assertEquals(null, phoneRouteTask(tasks, "maps", false))
        assertEquals(null, phoneRouteTask(tasks, "other", true))
        assertEquals(null, phoneRouteTask(tasks, "unknown", true))
    }

    @Test
    fun shortEdgeAndVelocity() {
        assertTrue(dashboardReturn(3840, 720, 210f, 10f, 900))
        assertTrue(dashboardReturn(1920, 720, 100f, 10f, 120))
        assertFalse(dashboardReturn(1920, 720, 100f, 10f, 900))
        assertFalse(dashboardReturn(1920, 720, -400f, 10f, 120))
        assertFalse(dashboardReturn(720, 1280, 210f, 200f, 120))
        assertFalse(dashboardReturn(720, 1280, 20f, 0f, 5))
    }
}
