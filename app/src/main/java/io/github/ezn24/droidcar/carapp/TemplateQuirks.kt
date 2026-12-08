/*
 * Ported from AARE (https://github.com/prototux/AARE), licensed under the GNU General Public License v3.0
 * (same as DroidCar); see NOTICE. Modified for DroidCar.
 */
package io.github.ezn24.droidcar.carapp

/** Template behaviour that only some apps get, by package (and versionCode where it matters). */
internal object TemplateQuirks {
    private const val WAZE = "com.waze"
    private val SAMPLES = setOf("androidx.car.app.sample.showcase", "androidx.car.app.sample.navigation")

    /**
     * Apps whose own action countdowns ("TimedActionParams" title variants, see
     * [io.github.ezn24.droidcar.carapp.templates.rowCountdown]) run. Other apps only get the default action's.
     */
    private val TIMED_ACTION_APPS =
        SAMPLES +
            setOf(
                WAZE,
                "com.ubercab.driver",
                "com.ubercab.driver.exo",
                "com.ubercab.driver.debug",
                "com.ubercab.driver.internal",
            )

    /** First Waze version for which a new MapTemplate header title is a new screen. */
    private const val WAZE_MAP_HEADER_FROM = 1030423L

    fun timedActionParams(packageName: String): Boolean = packageName in TIMED_ACTION_APPS

    /**
     * Apps that size their map renderer once per car session, from the first surface they get: a
     * later surface of another size (the dashboard's map card going full screen) is drawn at the old
     * size, with an empty strip beside it (#413). Their session is restarted on a new size instead.
     */
    private val MAP_SIZED_ONCE_APPS =
        setOf(
            "net.osmand",
            "net.osmand.plus",
            "net.osmand.dev", // SurfaceRenderer.setupOffscreenRenderer
            "com.tomtom.gplay.navapp",
        )

    fun mapSizedOnce(packageName: String): Boolean = packageName in MAP_SIZED_ONCE_APPS

    /**
     * The error screen of the patched Google Maps ("Google Maps car UI could not start: ..."), a normal template to the
     * library, so it stayed on the map card. The patch names Maps' obfuscated classes; on another Maps version the map runs,
     * but picking a search result ends the car session with "poe.<init> [int]" (RAV4 drive, 2026-12-09; "poe" is the
     * search-result class of Maps 26.43 / 26.44). The failure belongs to the session, the next one starts clean.
     */
    fun isOwnErrorScreen(templateId: String?): Boolean = templateId == "morphe-maps-error"

    /** Up this long the car UI works: the error came from something the driver tapped, not from the start. */
    fun brokeLater(upMillis: Long): Boolean = upMillis >= 8_000L

    /** Waze and its patched builds (Morphe's is `com.waze.morphe`). */
    private fun isWaze(packageName: String) = packageName == WAZE || packageName.startsWith("$WAZE.")

    /**
     * Density factor the app is told on top of the map display's. Waze laid its car screen out noticeably smaller than
     * Google Maps on a wide 1920x720 screen (user report 2026-12-03, ChairPlay), where 1.25 suited it; on a 1280x720
     * Toyota RAV4 the same 1.25 left a 512 dp wide map whose cards and road-name pill covered the road ahead (user
     * report 2026-12-06). So Waze's factor follows the full-screen map width: 1.25 at the ChairPlay map (~890 dp),
     * down to 0.9 on narrow screens (640 dp map -> 0.9). [fullMapWidthDp] <= 0 (unknown) keeps 1.
     */
    fun densityScale(
        packageName: String,
        fullMapWidthDp: Float = 0f,
    ): Float {
        if (!isWaze(packageName)) return 1f
        if (fullMapWidthDp <= 0f) return 1f
        return (fullMapWidthDp / WAZE_FULL_SCALE_WIDTH_DP).coerceIn(0.9f, 1.25f)
    }

    /** Full-screen map width (dp) at which Waze gets the full 1.25 (ChairPlay's ~890 dp map / 1.25). */
    private const val WAZE_FULL_SCALE_WIDTH_DP = 712f

    /**
     * Apps whose cluster map stays the whole map display instead of the area free of cards: cropped, Waze's map looked
     * worse than whole on the cluster (user decision 2026-12-03).
     */
    fun clusterShowsWholeMap(packageName: String): Boolean = isWaze(packageName)

    /**
     * Whether a MapTemplate from [packageName] with a new header title is a new screen rather than a
     * refresh of the current one. An app whose version can't be read doesn't get it.
     */
    fun mapHeaderStartsScreen(
        packageName: String,
        versionCode: Long?,
    ): Boolean =
        versionCode != null &&
            when (packageName) {
                in SAMPLES -> true
                WAZE -> versionCode >= WAZE_MAP_HEADER_FROM
                else -> false
            }
}
