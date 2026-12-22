package io.github.ezn24.droidcar.launcher

import io.github.ezn24.droidcar.airplay.VisibleArea
import io.github.ezn24.droidcar.airplay.VisibleArea.Insets
import io.github.ezn24.droidcar.airplay.VisibleArea.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScreenSafetyTest {
    @Test
    fun extremeManualSettingsStillLeaveRoomForControls() {
        val most = ScreenSafety(SafetyMode.MANUAL, VisibleArea.Insets(30, 30, 30, 30), listOf(100, 100, 100, 100))
        for ((w, h) in listOf(1896 to 554, 1080 to 2560, 800 to 480)) {
            val c = most.controls(w, h, null, null)
            org.junit.Assert.assertTrue("$w x $h width", w - c.left - c.right >= (w * MIN_CONTROL_SHARE).toInt())
            org.junit.Assert.assertTrue("$w x $h height", h - c.top - c.bottom >= (h * MIN_CONTROL_SHARE).toInt())
        }
        val mild = ControlInsets(100, 20, 120, 30)
        assertEquals(mild, mild.keepingRoom(1896, 554))
        assertEquals(ControlInsets(300, 166, 300, 166), ControlInsets(300, 400, 300, 400).keepingRoom(1000, 554))
    }

    private val gm = mapOf("manufacturer" to "General Motors", "model" to "A2LL")
    private val safe =
        mapOf(
            "originXPixels" to 178,
            "originYPixels" to 74,
            "widthPixels" to 1344,
            "heightPixels" to 474,
            "drawUIOutsideSafeArea" to true,
        )
    private val view = mapOf("widthPixels" to 1896, "heightPixels" to 554, "safeArea" to safe)
    private val display = mapOf("type" to 110, "viewAreas" to listOf(view))
    private val auto = ScreenSafety(SafetyMode.AUTO, Insets(), emptyList())

    @Test
    fun ct5MainScreenOnly() {
        val r = VisibleArea.advisory(gm, display, 1896, 554)
        assertEquals(Rect(178, 74, 1344, 474), r)
        // Controls keep only the right shoulder; the straight left, top and bottom sides are free (issue #4, 2026-12-22)
        assertEquals(Rect(0, 0, 1522, 554), auto.resolve(1896, 554, null, r))
        assertNull(VisibleArea.advisory(null, display, 1896, 554))
        assertNull(VisibleArea.advisory(gm, display + ("type" to 111), 1896, 554))
        assertNull(VisibleArea.advisory(gm, display + ("viewAreas" to listOf(view, view)), 1896, 554))
        assertNull(VisibleArea.advisory(gm, display, 1920, 720))
        assertEquals(Rect(0, 0, 1896, 554), auto.copy(mode = SafetyMode.OFF).resolve(1896, 554, r, r))
    }

    @Test
    fun cornersAreIndependentAndOnlyAppliedInManualMode() {
        val config = auto.copy(corners = listOf(0, 20, 0, 0))
        assertEquals(Rect(0, 0, 1920, 720), config.resolve(1920, 720, null, null))
        val manual = config.copy(mode = SafetyMode.MANUAL)
        assertEquals(Rect(0, 44, 1876, 676), manual.resolve(1920, 720, null, null))
        assertEquals(Rect(0, 44, 676, 1876), manual.resolve(720, 1920, null, null))
        assertEquals(Rect(0, 0, 1728, 720), manual.copy(edges = Insets(right = 10)).resolve(1920, 720, null, null))
    }

    @Test
    fun normalDisplaysAndReportedEdgesRemainUnchanged() {
        assertEquals(Rect(0, 0, 1920, 720), auto.resolve(1920, 720, null, null))
        val bike = Rect(0, 224, 800, 1056)
        assertEquals(bike, auto.resolve(800, 1280, bike, null))
        assertEquals(bike, auto.copy(mode = SafetyMode.MANUAL, edges = Insets(top = 10)).resolve(800, 1280, bike, null))
    }

    @Test
    fun advisoryEdgesOnlyAffectControlsInTheOverlappingPane() {
        val gm = Rect(178, 74, 1344, 474)
        val canvas = auto.canvas(1896, 554, null)
        assertEquals(Rect(0, 0, 1896, 554), canvas)
        val c = controlInsets(canvas, auto.resolve(1896, 554, null, gm))
        // The CT5 keeps only its right shoulder (issue #4, 2026-12-22)
        assertEquals(ControlInsets(right = 374), c)
        assertEquals(ControlInsets(), c.within(300, 80, 900, 460, 1896, 554))
        assertEquals(ControlInsets(right = 374), c.within(1100, 0, 796, 554, 1896, 554))
        val bike = Rect(0, 224, 800, 1056)
        assertEquals(bike, auto.canvas(800, 1280, bike))
        assertEquals(ControlInsets(), controlInsets(bike, bike))
    }

    @Test
    fun leftCornersDoNotPadRightMediaOrRightDock() {
        val manual = auto.copy(mode = SafetyMode.MANUAL, corners = listOf(50, 0, 20, 0))
        val c = manual.controls(1920, 720, null, null)
        assertEquals(ControlInsets(106, 106, 0, 44), c.dock(false, false))
        assertEquals(ControlInsets(), c.dock(false, true))
        assertEquals(ControlInsets(), c.within(1480, 10, 430, 700, 1920, 720))
        assertEquals(ControlInsets(), c.within(230, 10, 1200, 700, 1920, 720))
        assertEquals(ControlInsets(44, 0, 0, 44), c.dock(true, false))
    }

    @Test
    fun extendedRadiusProtectsOnlyTheAffectedEndAndLeavesUsableHeight() {
        val manual = auto.copy(mode = SafetyMode.MANUAL, corners = listOf(0, 100, 0, 100))
        val c = manual.controls(1920, 720, null, null)
        assertEquals(ControlInsets(0, 212, 212, 212), c.dock(false, true))
        assertEquals(ControlInsets(), c.within(10, 10, 430, 700, 1920, 720))
        assertEquals(ControlInsets(0, 202, 202, 202), c.within(1480, 10, 430, 700, 1920, 720))
    }

    @Test
    fun combinedEdgesAndLargeCornersKeepDockUsable() {
        val manual = ScreenSafety(SafetyMode.MANUAL, Insets(top = 30, bottom = 30), listOf(100, 0, 100, 0))
        val dock = manual.controls(1920, 720, null, null).dock(false, false)
        assertEquals(216, dock.top)
        assertEquals(216, dock.bottom)
        assertEquals(206, dock.left)
    }

    @Test
    fun curvedRightEdgeOnlyForMatchingAutoDisplay() {
        val r = VisibleArea.advisory(gm, display, 1896, 554)
        val edge = requireNotNull(SlopedEdge.from(SafetyMode.AUTO, 1896, 554, null, r))
        assertEquals(374, edge.rightAt(74))
        assertEquals(53, edge.rightAt(554))
        for (i in 0 until 554) org.junit.Assert.assertTrue(edge.rightAt(i) >= edge.rightAt(i + 1))
        assertNull(SlopedEdge.from(SafetyMode.MANUAL, 1896, 554, null, r))
        assertNull(SlopedEdge.from(SafetyMode.OFF, 1896, 554, null, r))
        assertNull(SlopedEdge.from(SafetyMode.AUTO, 1896, 554, r, r))
        assertNull(SlopedEdge.from(SafetyMode.AUTO, 1896, 554, null, null))
        assertNull(SlopedEdge.from(SafetyMode.AUTO, 1920, 720, null, r))
        val scaled = VisibleArea.inStream(requireNotNull(r), Insets(), 1896, 554, 948, 278)
        val small = requireNotNull(SlopedEdge.from(SafetyMode.AUTO, 948, 278, null, scaled))
        org.junit.Assert.assertTrue(kotlin.math.abs(edge.rightAt(300) / 2 - small.rightAt(150)) <= 2)
    }

    @Test
    fun gridKeepsRoomForCompleteLabels() {
        assertEquals(CellFit(63, 6, 7), fitCell(100, 17, 63, 6, 8))
        for (height in 48..160) {
            val fit = fitCell(height, 24, (height * 0.63f).toInt(), 9, 12)
            org.junit.Assert.assertTrue(fit.icon > 0 && fit.icon + 24 + fit.gap + fit.padding * 2 <= height)
        }
    }

    @Test
    fun topRightCornerLeavesLeftToolbarUpAndProtectsCloseAll() {
        val c = auto.copy(mode = SafetyMode.MANUAL, corners = listOf(0, 100, 0, 0)).controls(1896, 554, null, null)
        assertEquals(ControlInsets(right = 554), c.band(0, 0))
        assertEquals(ControlInsets(right = 450), c.band(10, 460))
        assertEquals(ControlInsets(right = 75), c.band(277, 0))
        assertEquals(ControlInsets(), c.band(554, 0))
        assertEquals(ControlInsets(), c.dock(false, false))
    }

    @Test
    fun bottomCornerAndAdvisoryRespectBandPosition() {
        val c = auto.copy(mode = SafetyMode.MANUAL, corners = listOf(0, 0, 0, 100)).controls(1896, 554, null, null)
        assertEquals(75, c.band(0, 277).right)
        val r = VisibleArea.advisory(gm, display, 1896, 554)
        val edge = SlopedEdge.from(SafetyMode.AUTO, 1896, 554, null, r)
        val gmControls = auto.controls(1896, 554, null, r)
        assertEquals(ControlInsets(right = 374), gmControls.band(74, 410, edge))
        assertEquals(168, gmControls.band(277, 60, edge).right)
        assertEquals(ControlInsets(), ControlInsets().band(10, 100))
    }
}
