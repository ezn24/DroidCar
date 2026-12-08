package io.github.ezn24.droidcar.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppWindowLogTest {
    private val dump =
        """
        Display #21 (activities from top to bottom):
          * Task{74f1ce1 #46646 type=standard A=10296:com.autonavi.minimap U=0 visible=true}
            * Hist  #1: ActivityRecord{15928233 u0 com.autonavi.minimap/com.autonavi.map.activity.NewMapActivity t46646}
              CurrentConfiguration={1.0 [zh_CN] ldltr sw494dp w494dp h518dp 200dpi nrml port -touch winConfig={ mBounds=Rect(205, 0 - 481, 612) mMaxBounds=Rect(0, 0 - 686, 612)}}
              bounds=Rect(205, 0 - 481, 612)
              requestedOrientation=SCREEN_ORIENTATION_PORTRAIT
                letterboxReason=FIXED_ORIENTATION
            * Hist  #0: ActivityRecord{25928233 u0 com.autonavi.minimap/com.autonavi.map.activity.SplashActivity t46646}
              bounds=Rect(0, 0 - 686, 612)
        Display #0 (activities from top to bottom):
          * Task{84f1ce1 #46650 type=standard A=10296:com.autonavi.minimap U=0 visible=true}
            * Hist  #0: ActivityRecord{35928233 u0 com.autonavi.minimap/com.autonavi.map.activity.NewMapActivity t46650}
              CurrentConfiguration={1.0 [zh_CN] ldltr sw411dp w900dp h411dp 480dpi nrml long land winConfig={ mMaxBounds=Rect(0, 0 - 2992, 1344)}}
              bounds=Rect(0, 0 - 2992, 1344)
        """.trimIndent()

    @Test
    fun oneLinePerTaskOnEveryDisplay() {
        val screens = AppWindowLog.screensOf("com.autonavi.minimap", dump)
        assertEquals(listOf(21, 0), screens.map { it.display })
        assertEquals(
            "#21 NewMapActivity t46646 276x612 of 686x612 port asked=PORTRAIT letterbox=FIXED_ORIENTATION",
            screens[0].toString(),
        )
        assertEquals("#0 NewMapActivity t46650 2992x1344 of 2992x1344 land asked=?", screens[1].toString())
        assertTrue(AppWindowLog.screensOf("com.ss.android.ugc.aweme.lite", dump).isEmpty())
    }

    @Test
    fun secureFlagOnlyCountsForTheAppsOwnWindow() {
        val windows =
            """
            Window #1 Window{aaa u0 other.app/other.app.Main}:
              mAttrs={(0,0)(fillxfill) ty=BASE_APPLICATION
                fl=LAYOUT_IN_SCREEN SECURE HARDWARE_ACCELERATED
            Window #2 Window{bbb u0 my.app/my.app.Main}:
                fl=LAYOUT_IN_SCREEN HARDWARE_ACCELERATED
            """.trimIndent()
        assertTrue(AppWindowLog.forbidsCapture("other.app", windows))
        assertFalse(AppWindowLog.forbidsCapture("my.app", windows))
    }
}
