package io.github.ezn24.droidcar.carapp

import android.content.ComponentName
import android.content.Context
import androidx.car.app.model.Distance
import androidx.car.app.navigation.model.Maneuver
import androidx.car.app.navigation.model.Trip
import io.github.ezn24.droidcar.iap2.RouteGuidanceUpdate
import io.github.ezn24.droidcar.nav.CarRouteGuidance
import io.github.ezn24.droidcar.nav.NavInfo

/**
 * Car UI for the map, automatic: when the chosen map app has a Car App Library navigation service, the launcher opens
 * [CarAppMapActivity] hosting that service on the map display instead of the app's phone activity. Most store builds
 * accept only Google's host (Android Auto): such an app refuses at the first connection, falls back to its phone
 * activity ([CarAppMapActivity] does that) and is remembered here per version, so it is not tried again until it is
 * updated (a patched build, e.g. Morphe's "Accept AARE as car host" for Waze or "Native navigation for any Android Auto
 * host" for Google Maps, then gets its car UI). A failure that may pass (no answer, a crash at start) only skips the car
 * UI until the next connection.
 */
object CarUiMaps {
    private const val PREFS = "car_ui_maps"

    // A new key drops entries stored by mistake: v1 when a crash counted as a refusal (2026-12-03), v2 when our own
    // early onConfigurationChanged ("Host handshake required") did (2026-12-07)
    private const val KEY_REFUSED = "refused_v3"

    /** Car services per package, found once per process (package changes are rare; a restart refreshes it). */
    private val services = HashMap<String, ComponentName?>()

    /** Packages that failed to start this session (not remembered across connections). */
    private val skippedThisSession = HashSet<String>()

    /** The navigation car service of [pkg], or null when it has none or refuses DroidCar. Background thread. */
    fun serviceFor(
        context: Context,
        pkg: String,
    ): ComponentName? {
        synchronized(services) {
            if (pkg in skippedThisSession) return null
        }
        if (refusedKey(context, pkg) in refused(context)) return null
        synchronized(services) { if (services.containsKey(pkg)) return services[pkg] }
        val found =
            runCatching {
                CarAppCatalog.query(context, iconSizePx = 48).firstOrNull { it.packageName == pkg && it.isNavigation }?.service
            }.getOrNull()
        synchronized(services) { services[pkg] = found }
        return found
    }

    /** The car UI of [pkg] could not start; [permanent] = the app refuses DroidCar as its host (kept until it updates). */
    fun markFailed(
        context: Context,
        pkg: String,
        permanent: Boolean,
    ) {
        synchronized(services) { skippedThisSession += pkg }
        if (!permanent) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Older versions of the same package are dropped: only the installed version's answer matters
        val kept = refused(context).filterNot { it.substringBeforeLast(':') == pkg }.toSet()
        prefs.edit().putStringSet(KEY_REFUSED, kept + refusedKey(context, pkg)).apply()
    }

    /** A new connection tries the apps that failed for a passing reason again. */
    fun onSessionStart() = synchronized(services) { skippedThisSession.clear() }

    // ---- Alert duration (user request 2026-12-10: Waze's hazard alerts stayed too long or too short) ----

    /** Choices in seconds: 0 = as long as the app asks, -1 = until closed by hand. */
    val ALERT_SECONDS = intArrayOf(0, 3, 5, 8, 10, 15, 30, -1)

    private const val KEY_ALERT_SECONDS = "alert_seconds"

    fun alertSeconds(context: Context): Int = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_ALERT_SECONDS, 0)

    fun setAlertSeconds(
        context: Context,
        seconds: Int,
    ) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_ALERT_SECONDS, seconds)
            .apply()
    }

    /** How long an alert of [appMillis] stays (0 = until closed). */
    fun alertMillis(
        context: Context,
        appMillis: Long,
    ): Long =
        when (val s = alertSeconds(context)) {
            0 -> appMillis
            -1 -> 0L
            else -> s * 1000L
        }

    /** Forget the cached lookups (an app was installed or updated). */
    fun invalidate() = synchronized(services) { services.clear() }

    private fun refused(context: Context): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(KEY_REFUSED, emptySet()).orEmpty()

    private fun refusedKey(
        context: Context,
        pkg: String,
    ): String {
        val version = runCatching { context.packageManager.getPackageInfo(pkg, 0).longVersionCode }.getOrDefault(0L)
        return "$pkg:$version"
    }
}

/**
 * The trip the hosted navigation app reports through `INavigationHost.updateTrip` (maneuver, distances, ETA, roads),
 * turned into DroidCar's route guidance for the head unit's cluster / HUD. Exact data from the app itself, so the
 * screen reading of [io.github.ezn24.droidcar.nav.NavAccessibilityService] is not needed while a car app is the map.
 */
object CarAppGuidance {
    @Volatile
    private var source: String? = null

    fun onTrip(
        conn: CarAppConnection?,
        trip: Trip?,
    ) {
        val pkg = conn?.info?.packageName
        val previous = source
        if (trip == null || pkg == null) {
            source = null
            previous?.let { CarRouteGuidance.publish(it, null) }
            return
        }
        if (previous != null && previous != pkg) CarRouteGuidance.publish(previous, null)
        source = pkg
        // Published even before a head unit subscribes: the app sends a trip only when it changes, and a subscription
        // that comes later must find the current maneuver (publish itself ignores it while cluster info is off)
        CarRouteGuidance.publish(pkg, navInfoOf(pkg, trip), untilRemoved = true)
    }

    internal fun navInfoOf(
        pkg: String,
        trip: Trip,
    ): NavInfo {
        val step = trip.steps.firstOrNull()
        val stepEstimate = trip.stepTravelEstimates.firstOrNull()
        val destination = trip.destinationTravelEstimates.firstOrNull()
        val maneuver = step?.maneuver
        val type = maneuver?.let { maneuverType(it) }
        val remainingSeconds = destination?.remainingTimeSeconds?.takeIf { it >= 0 }
        return NavInfo(
            source = pkg,
            toManeuver = stepEstimate?.remainingDistance?.let(::distanceOf),
            instruction = step?.cue?.toString().orEmpty(),
            maneuverType = type,
            junction = RouteGuidanceUpdate.junctionFor(type),
            afterRoad = step?.road?.toString().orEmpty(),
            currentRoad = trip.currentRoad?.toString().orEmpty(),
            destination =
                trip.destinations
                    .firstOrNull()
                    ?.name
                    ?.toString()
                    .orEmpty()
                    .trim(),
            remaining = destination?.remainingDistance?.let(::distanceOf),
            timeRemainingSeconds = remainingSeconds,
            etaEpochSeconds =
                destination?.arrivalTimeAtDestination?.timeSinceEpochMillis?.let { it / 1000 }
                    ?: remainingSeconds?.let { System.currentTimeMillis() / 1000 + it },
            exitAngle = maneuver?.roundaboutExitAngle?.takeIf { it > 0 } ?: RouteGuidanceUpdate.exitAngleFor(type),
            lanes = step?.lanes?.let { lanesOf(it, type) }.orEmpty(),
        )
    }

    /**
     * The step's lane row in iAP2 terms (angles as [io.github.ezn24.droidcar.nav.LaneIcon] reads them: 0 straight,
     * -45 / 45 slight, -90 / 90 turn, -135 / 135 sharp, -180 / 180 U-turn left / right). A lane with an unknown shape
     * withholds the whole row: never send a wrong lane.
     */
    internal fun lanesOf(
        lanes: List<androidx.car.app.navigation.model.Lane>,
        maneuverType: Int?,
    ): List<RouteGuidanceUpdate.Lane> {
        val wanted = maneuverType?.let(::directionOf)
        return lanes.map { lane ->
            val dirs = lane.directions.map { angleOf(it.shape) ?: return emptyList() }
            if (dirs.isEmpty()) return emptyList()
            val recommended = lane.directions.filter { it.isRecommended }.mapNotNull { angleOf(it.shape) }
            val preferred =
                when {
                    recommended.isEmpty() -> null
                    recommended.size == 1 -> recommended[0]
                    wanted != null && wanted in recommended -> wanted
                    else -> recommended[0]
                }
            RouteGuidanceUpdate.Lane(dirs.distinct(), preferred)
        }
    }

    private fun angleOf(shape: Int): Int? =
        when (shape) {
            androidx.car.app.navigation.model.LaneDirection.SHAPE_STRAIGHT -> 0
            androidx.car.app.navigation.model.LaneDirection.SHAPE_SLIGHT_LEFT -> -45
            androidx.car.app.navigation.model.LaneDirection.SHAPE_SLIGHT_RIGHT -> 45
            androidx.car.app.navigation.model.LaneDirection.SHAPE_NORMAL_LEFT -> -90
            androidx.car.app.navigation.model.LaneDirection.SHAPE_NORMAL_RIGHT -> 90
            androidx.car.app.navigation.model.LaneDirection.SHAPE_SHARP_LEFT -> -135
            androidx.car.app.navigation.model.LaneDirection.SHAPE_SHARP_RIGHT -> 135
            androidx.car.app.navigation.model.LaneDirection.SHAPE_U_TURN_LEFT -> -180
            androidx.car.app.navigation.model.LaneDirection.SHAPE_U_TURN_RIGHT -> 180
            else -> null
        }

    private fun directionOf(type: Int): Int? =
        when (type) {
            RouteGuidanceUpdate.TYPE_LEFT -> -90
            RouteGuidanceUpdate.TYPE_RIGHT -> 90
            RouteGuidanceUpdate.TYPE_SLIGHT_LEFT, RouteGuidanceUpdate.TYPE_KEEP_LEFT -> -45
            RouteGuidanceUpdate.TYPE_SLIGHT_RIGHT, RouteGuidanceUpdate.TYPE_KEEP_RIGHT -> 45
            RouteGuidanceUpdate.TYPE_SHARP_LEFT -> -135
            RouteGuidanceUpdate.TYPE_SHARP_RIGHT -> 135
            RouteGuidanceUpdate.TYPE_STRAIGHT -> 0
            RouteGuidanceUpdate.TYPE_U_TURN -> -180
            else -> null
        }

    /** Car App Library maneuver -> iAP2 ManeuverType (null = no close match: left out, never guessed). */
    private fun maneuverType(m: Maneuver): Int? =
        when (m.type) {
            Maneuver.TYPE_TURN_NORMAL_LEFT -> RouteGuidanceUpdate.TYPE_LEFT
            Maneuver.TYPE_TURN_NORMAL_RIGHT -> RouteGuidanceUpdate.TYPE_RIGHT
            Maneuver.TYPE_TURN_SLIGHT_LEFT -> RouteGuidanceUpdate.TYPE_SLIGHT_LEFT
            Maneuver.TYPE_TURN_SLIGHT_RIGHT -> RouteGuidanceUpdate.TYPE_SLIGHT_RIGHT
            Maneuver.TYPE_TURN_SHARP_LEFT -> RouteGuidanceUpdate.TYPE_SHARP_LEFT
            Maneuver.TYPE_TURN_SHARP_RIGHT -> RouteGuidanceUpdate.TYPE_SHARP_RIGHT
            Maneuver.TYPE_KEEP_LEFT, Maneuver.TYPE_FORK_LEFT -> RouteGuidanceUpdate.TYPE_KEEP_LEFT
            Maneuver.TYPE_KEEP_RIGHT, Maneuver.TYPE_FORK_RIGHT -> RouteGuidanceUpdate.TYPE_KEEP_RIGHT
            Maneuver.TYPE_U_TURN_LEFT, Maneuver.TYPE_U_TURN_RIGHT -> RouteGuidanceUpdate.TYPE_U_TURN
            Maneuver.TYPE_STRAIGHT, Maneuver.TYPE_NAME_CHANGE -> RouteGuidanceUpdate.TYPE_STRAIGHT
            Maneuver.TYPE_OFF_RAMP_SLIGHT_LEFT, Maneuver.TYPE_OFF_RAMP_NORMAL_LEFT -> RouteGuidanceUpdate.TYPE_HIGHWAY_OFF_RAMP_LEFT
            Maneuver.TYPE_OFF_RAMP_SLIGHT_RIGHT, Maneuver.TYPE_OFF_RAMP_NORMAL_RIGHT -> RouteGuidanceUpdate.TYPE_HIGHWAY_OFF_RAMP_RIGHT
            Maneuver.TYPE_ON_RAMP_SLIGHT_LEFT, Maneuver.TYPE_ON_RAMP_NORMAL_LEFT, Maneuver.TYPE_ON_RAMP_SHARP_LEFT,
            Maneuver.TYPE_ON_RAMP_U_TURN_LEFT, Maneuver.TYPE_ON_RAMP_SLIGHT_RIGHT, Maneuver.TYPE_ON_RAMP_NORMAL_RIGHT,
            Maneuver.TYPE_ON_RAMP_SHARP_RIGHT, Maneuver.TYPE_ON_RAMP_U_TURN_RIGHT,
            -> RouteGuidanceUpdate.TYPE_ON_RAMP
            Maneuver.TYPE_ROUNDABOUT_ENTER_CW, Maneuver.TYPE_ROUNDABOUT_ENTER_CCW -> RouteGuidanceUpdate.TYPE_ENTER_ROUNDABOUT
            Maneuver.TYPE_ROUNDABOUT_EXIT_CW, Maneuver.TYPE_ROUNDABOUT_EXIT_CCW -> RouteGuidanceUpdate.TYPE_EXIT_ROUNDABOUT
            Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CW, Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW,
            Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CW_WITH_ANGLE, Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW_WITH_ANGLE,
            ->
                m.roundaboutExitNumber
                    .takeIf { it in 1..19 }
                    ?.let { RouteGuidanceUpdate.TYPE_ROUNDABOUT_EXIT_1 + it - 1 }
                    ?: RouteGuidanceUpdate.TYPE_ENTER_ROUNDABOUT
            Maneuver.TYPE_FERRY_BOAT, Maneuver.TYPE_FERRY_TRAIN -> RouteGuidanceUpdate.TYPE_ENTER_FERRY
            Maneuver.TYPE_DESTINATION, Maneuver.TYPE_DESTINATION_STRAIGHT, Maneuver.TYPE_DESTINATION_LEFT,
            Maneuver.TYPE_DESTINATION_RIGHT,
            -> RouteGuidanceUpdate.TYPE_ARRIVE
            else -> null
        }

    /** The app's own display value and unit; meters for the value the receiver computes with. */
    private fun distanceOf(d: Distance): RouteGuidanceUpdate.Distance {
        val v = d.displayDistance
        val text = if (v == Math.floor(v)) v.toLong().toString() else "%.1f".format(java.util.Locale.ROOT, v)
        return when (d.displayUnit) {
            Distance.UNIT_KILOMETERS, Distance.UNIT_KILOMETERS_P1 ->
                RouteGuidanceUpdate.Distance((v * 1000).toLong(), text, RouteGuidanceUpdate.UNIT_KM)
            Distance.UNIT_MILES, Distance.UNIT_MILES_P1 ->
                RouteGuidanceUpdate.Distance((v * 1609.344).toLong(), text, RouteGuidanceUpdate.UNIT_MILES)
            Distance.UNIT_FEET -> RouteGuidanceUpdate.Distance((v * 0.3048).toLong(), text, RouteGuidanceUpdate.UNIT_FEET)
            Distance.UNIT_YARDS -> RouteGuidanceUpdate.Distance((v * 0.9144).toLong(), text, RouteGuidanceUpdate.UNIT_YARDS)
            else -> RouteGuidanceUpdate.Distance(v.toLong(), text, RouteGuidanceUpdate.UNIT_METERS)
        }
    }
}
