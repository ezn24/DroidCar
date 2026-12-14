package io.github.ezn24.droidcar.launcher

import io.github.ezn24.droidcar.launcher.settings.DisplayPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DashboardShareTest {
    @Test
    fun switchingPresetsAndRestoringAutoKeepsTouchAndDisplayBoundsTogether() {
        for ((width, height, left) in listOf(Triple(1800, 554, 96), Triple(1280, 600, 0), Triple(800, 960, 0), Triple(720, 1056, 80))) {
            val vertical = height > width
            val original = VirtualLauncher.dashboardSplit(width, height, left, vertical, 0)
            for (percent in listOf(80, 60, 70, 65, 75, 0)) {
                val pane = VirtualLauncher.dashboardSplit(width, height, left, vertical, percent)
                if (percent == 0) assertEquals(original, pane)
                for (swapped in listOf(false, true)) {
                    val map =
                        io.github.ezn24.droidcar.render
                            .mapPaneBounds(width + left, height, left, pane.center, vertical, swapped)
                    val media =
                        io.github.ezn24.droidcar.render
                            .mediaPaneBounds(width + left, height, left, pane.center, vertical, swapped)
                    assertEquals(pane.width, map.width)
                    assertEquals(pane.height, map.height)
                    val x = (media.left + media.right) / 2f
                    val y = (media.top + media.bottom) / 2f
                    assertEquals(true, media.contains(x, y))
                    assertEquals(false, map.contains(x, y))
                    val total = if (vertical) media.height + map.height else media.width + map.width
                    assertEquals(pane.fraction * total, (if (vertical) map.height else map.width).toFloat(), 1f)
                }
            }
        }
    }

    @Test
    fun automaticAndOutOfRangeUseExistingGeometry() {
        for (value in listOf(-1, 0, 59, 63, 81, 100)) assertNull(DisplayPrefs.fixedMapFraction(value))
        assertEquals(listOf("Auto", "80 : 20", "75 : 25", "70 : 30", "65 : 35", "60 : 40"), DisplayPrefs.shareLabels("Auto"))
        for (value in listOf(60, 65, 70, 75, 80)) {
            val fraction = requireNotNull(DisplayPrefs.fixedMapFraction(value))
            assertEquals(value.toFloat(), fraction * 100f, 0.001f)
            assertEquals(fraction, VirtualLauncher.clampDashSplitFraction(fraction), 0f)
        }
    }
}
