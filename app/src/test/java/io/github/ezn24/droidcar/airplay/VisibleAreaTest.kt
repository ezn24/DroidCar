package io.github.ezn24.droidcar.airplay

import io.github.ezn24.droidcar.airplay.VisibleArea.Insets
import io.github.ezn24.droidcar.airplay.VisibleArea.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisibleAreaTest {
    private val text: (Any?) -> String? = { it?.toString() }

    private fun rect(
        x: Long,
        y: Long,
        w: Long,
        h: Long,
    ) = mapOf("originXPixels" to x, "originYPixels" to y, "widthPixels" to w, "heightPixels" to h)

    private fun bike(
        originY: Long,
        panelW: Long = 800,
    ) = mapOf(
        "displayPanels" to
            listOf(
                mapOf(
                    "widthPixels" to panelW,
                    "heightPixels" to 1280L,
                    "initialVideoStreams" to listOf(mapOf("uuid" to "S1", "originXPixels" to 0L, "originYPixels" to originY)),
                    "properties" to listOf("showsInstruments"),
                ),
            ),
    )

    private val display = mapOf("uuid" to "s1")

    @Test
    fun theBikesInstrumentsAreLeftOut() {
        val area = VisibleArea.reported(bike(224), display, 800, 1280, text)
        assertEquals(Rect(0, 224, 800, 1056), area)
        assertEquals(Rect(0, 224, 800, 1056), VisibleArea.inStream(area, Insets(), 800, 1280, 800, 1280))
        assertEquals("scaled stream", Rect(0, 112, 400, 528), VisibleArea.inStream(area, Insets(), 800, 1280, 400, 640))
    }

    @Test
    fun aTooSmallReportIsWidenedByHand() {
        val area = VisibleArea.reported(bike(80), display, 800, 1280, text)
        assertEquals(Rect(0, 80, 800, 1200), area)
        assertEquals(Rect(0, 232, 800, 1048), VisibleArea.inStream(area, Insets(top = 18), 800, 1280, 800, 1280))
    }

    @Test
    fun aDisplayOnALargerPanelIsFullyVisible() {
        assertEquals(Rect(0, 0, 800, 1280), VisibleArea.reported(bike(224, panelW = 1600), display, 800, 1280, text))
        assertEquals(Rect(0, 0, 800, 1280), VisibleArea.reported(bike(224), mapOf("uuid" to "other"), 800, 1280, text))
        assertEquals(Rect(0, 0, 800, 1280), VisibleArea.reported(null, null, 800, 1280, text))
    }

    @Test
    fun safeAreaCountsOnlyWhenNothingMayBeDrawnOutside() {
        fun car(drawOutside: Boolean) =
            mapOf(
                "viewAreas" to
                    listOf(rect(0, 0, 1920, 720) + ("safeArea" to rect(278, 44, 1408, 476) + ("drawUIOutsideSafeArea" to drawOutside))),
            )
        assertEquals(Rect(0, 0, 1920, 720), VisibleArea.reported(null, car(true), 1920, 720, text))
        assertEquals(Rect(278, 44, 1408, 476), VisibleArea.reported(null, car(false), 1920, 720, text))
    }

    @Test
    fun severalViewAreasAndAbsurdOnesAreIgnored() {
        val two = mapOf("viewAreas" to listOf(rect(0, 0, 1200, 720), rect(0, 0, 1920, 720)))
        assertEquals(Rect(0, 0, 1920, 720), VisibleArea.reported(null, two, 1920, 720, text))
        val tiny = mapOf("viewAreas" to listOf(rect(0, 0, 300, 200)))
        assertEquals(Rect(0, 0, 1920, 720), VisibleArea.reported(null, tiny, 1920, 720, text))
    }

    @Test
    fun theLargestManualSettingStillLeavesAnEvenPicture() {
        val r = VisibleArea.inStream(Rect(0, 0, 1160, 540), Insets(30, 30, 30, 30), 1160, 540, 1450, 674)
        assertTrue(r.width in 560..582 && r.height in 260..270)
        assertTrue(listOf(r.left, r.top, r.width, r.height).all { it % 2 == 0 })
    }

    @Test
    fun manualMarginsOnlyRemoveSpaceBeyondReportedEdges() {
        val bike = VisibleArea.Rect(0, 224, 800, 1056)
        val insets = VisibleArea.Insets(left = 5, top = 10)
        assertEquals(VisibleArea.Rect(40, 0, 760, 1056), VisibleArea.manualWithin(bike, 800, 1280, 800, 1056, insets))
        assertEquals(VisibleArea.Rect(96, 72, 1824, 648), VisibleArea.manualWithin(null, 1920, 720, 1920, 720, insets))
    }
}
