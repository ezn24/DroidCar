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

    /** Waze and its patched builds (Morphe's is `com.waze.morphe`). */
    private fun isWaze(packageName: String) = packageName == WAZE || packageName.startsWith("$WAZE.")

    /**
     * Density factor the app is told on top of the map display's: Waze laid its car screen out noticeably smaller than
     * Google Maps on the same 200 dpi display (user report 2026-12-03, ChairPlay 1920x720), so it gets a 25% larger
     * density (configuration and map surface; our own cards keep theirs).
     */
    fun densityScale(packageName: String): Float = if (isWaze(packageName)) 1.25f else 1f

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
