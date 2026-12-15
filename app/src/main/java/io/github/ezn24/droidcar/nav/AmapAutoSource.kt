package io.github.ezn24.droidcar.nav

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import io.github.ezn24.droidcar.iap2.RouteGuidanceUpdate

/**
 * Amap's car edition (`com.autonavi.amapauto`) announces guidance through its public "standard broadcast"
 * (`AUTONAVI_STANDARD_BROADCAST_SEND`; it receives commands on `..._RECV`, seen in its manifest, version
 * 9.5.0.600013). KEY_TYPE 10001 carries the next maneuver as numbers and plain fields, so no screen reading is
 * needed; KEY_TYPE 10019 carries the navigation state. Field names and the ICON table follow Amap's public car
 * integration documentation. Measured on the S24 (2026-11-29, mock drive in Beijing): KEY_TYPE 10001 arrives about
 * once a second while navigating, numbers as int; ICON 66 (screen: straight arrow bending right past a side
 * road, "进入") is outside the documented table and stays unknown. Each new ICON value is logged in an
 * `AMAP-AUTO:` line (numbers only, never road names) so the table can be checked against the screen.
 */
object AmapAutoSource {
    const val PACKAGE = "com.autonavi.amapauto"
    private const val ACTION_SEND = "AUTONAVI_STANDARD_BROADCAST_SEND"
    private const val TYPE_GUIDE = 10001
    private const val TYPE_STATE = 10019
    private const val TYPE_LANES = 13012

    // KEY_TYPE 10019 EXTRA_STATE values that end guidance (9 = navigation ended, 12 = arrived... per docs)
    private val END_STATES = setOf(9, 12, 39)

    @Volatile
    var log: (String) -> Unit = {}

    @Volatile
    private var registered = false

    @Volatile
    private var lastLoggedIcon: Int? = null

    @Volatile
    private var lastLoggedState: Int? = null

    @Volatile
    private var keysLogged = false

    /** Latest lane row (13012 arrives only when the row changes; every 10001 reading carries it). */
    @Volatile
    private var laneCells: List<LaneCell> = emptyList()

    @Volatile
    private var lastLoggedLanes: String? = null

    @Volatile
    private var currentManeuverType: Int? = null

    private val loggedTypes =
        java.util.concurrent.ConcurrentHashMap
            .newKeySet<Int>()

    private val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                val extras = intent.extras ?: return
                runCatching { handle(extras) }.onFailure { log("AMAP-AUTO: could not read a broadcast: ${it.javaClass.simpleName}") }
            }
        }

    fun register(context: Context) {
        if (registered) return
        val filter = IntentFilter(ACTION_SEND)
        val app = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            app.registerReceiver(receiver, filter)
        }
        registered = true
    }

    /** Latest extras per KEY_TYPE, only for the adb-triggered NAV-DUMP (may contain road names / coordinates). */
    private val lastByType = java.util.concurrent.ConcurrentHashMap<Int, String>()

    fun dumpToLog(log: (String) -> Unit) {
        log("NAV-DUMP: Amap car broadcasts: ${lastByType.size} types")
        lastByType.toSortedMap().forEach { (type, text) -> log("NAV-DUMP:   $type $text") }
    }

    private fun describe(extras: Bundle): String =
        extras.keySet().sorted().joinToString(" ") { key ->
            @Suppress("DEPRECATION")
            "$key=${extras.get(key).toString().take(2000)}"
        }

    private fun handle(extras: Bundle) {
        extras.intOrNull("KEY_TYPE")?.let { lastByType[it] = describe(extras) }
        when (val type = extras.intOrNull("KEY_TYPE")) {
            TYPE_GUIDE -> onGuide(extras)
            TYPE_LANES -> onLanes(extras.getString("EXTRA_DRIVE_WAY"))
            TYPE_STATE -> {
                val state = extras.intOrNull("EXTRA_STATE")
                if (state != lastLoggedState) {
                    lastLoggedState = state
                    log("AMAP-AUTO: state $state")
                }
                if (state in END_STATES) CarRouteGuidance.publish(PACKAGE, null)
            }
            else -> if (type != null && loggedTypes.add(type)) log("AMAP-AUTO: broadcast type $type")
        }
    }

    private fun onGuide(extras: Bundle) {
        val icon = extras.intOrNull("ICON") ?: extras.intOrNull("NEW_ICON")
        val toManeuver = extras.intOrNull("SEG_REMAIN_DIS")
        // Road names never go to the log (location data); the numbers are enough to check the ICON table.
        if (!keysLogged) {
            keysLogged = true
            log("AMAP-AUTO: guide keys=${extras.keySet().sorted().joinToString(",")}")
        }
        if (icon != lastLoggedIcon) {
            lastLoggedIcon = icon
            log(
                "AMAP-AUTO: guide icon=$icon -> type=${maneuverOf(icon)?.first} seg=$toManeuver " +
                    "route=${extras.intOrNull("ROUTE_REMAIN_DIS")} time=${extras.intOrNull("ROUTE_REMAIN_TIME")} " +
                    "roundabout=${extras.intOrNull("ROUNG_ABOUT_NUM")} type=${extras.intOrNull("TYPE")}",
            )
        }
        if (!CarRouteGuidance.isWanted) return
        val maneuver = maneuverOf(icon)
        currentManeuverType = maneuver?.first
        val remainSeconds = extras.intOrNull("ROUTE_REMAIN_TIME")?.toLong()
        val info =
            NavInfo(
                source = PACKAGE,
                toManeuver = toManeuver?.let { distanceOf(it.toLong()) },
                maneuverType = maneuver?.first,
                junction = maneuver?.second,
                afterRoad = extras.getString("NEXT_ROAD_NAME").orEmpty().trim(),
                currentRoad = extras.getString("CUR_ROAD_NAME").orEmpty().trim(),
                destination =
                    extras
                        .getString("DESTINATION_NAME")
                        .orEmpty()
                        .ifBlank { extras.getString("END_POI_NAME").orEmpty() }
                        .trim(),
                remaining = extras.intOrNull("ROUTE_REMAIN_DIS")?.let { distanceOf(it.toLong()) },
                timeRemainingSeconds = remainSeconds,
                etaEpochSeconds = remainSeconds?.let { System.currentTimeMillis() / 1000 + it },
                lanes = lanesOf(laneCells, maneuver?.first),
            )
        CarRouteGuidance.publish(PACKAGE, info)
    }

    private fun onLanes(json: String?) {
        val cells = parseLanes(json)
        laneCells = cells
        val summary = cells.joinToString(",") { "${it.code}${if (it.advised) "*" else ""}" }
        if (summary != lastLoggedLanes) {
            lastLoggedLanes = summary
            log("AMAP-AUTO: lanes [$summary] -> ${lanesOf(cells, currentManeuverType).size} lanes sent")
        }
    }

    internal data class LaneCell(
        val code: Int,
        val advised: Boolean,
    )

    /** `EXTRA_DRIVE_WAY` JSON; disabled or malformed = no lane row. */
    internal fun parseLanes(json: String?): List<LaneCell> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val root = org.json.JSONObject(json)
            if (!root.optBoolean("drive_way_enabled", false)) return emptyList()
            val array = root.optJSONArray("drive_way_info") ?: return emptyList()
            (0 until array.length()).map { i ->
                val lane = array.getJSONObject(i)
                LaneCell(
                    lane.optString("drive_way_lane_Back_icon").trim().toIntOrNull() ?: -1,
                    lane.optBoolean("trafficLaneAdvised", false),
                )
            }
        }.getOrDefault(emptyList())
    }

    /**
     * `drive_way_lane_Back_icon` is Amap's lane picture index, built in its native HMI (`libhsl.so`,
     * `hsl::GuideInfoExport::InitLandList`, read from the 9.5.0.600013 binary 2026-11-29) from a lane key
     * (lane action, highlighted action): [LANE_ICONS] is that table reversed. Actions (bl::LaneAction): 0 straight,
     * 1 left, 3 right, 5 U-turn left, 8 U-turn right, the other values combinations of them ([LANE_ARROWS], read off
     * which highlights each one allows); the highlighted action is the way the route goes (null = lane not on the
     * route, drawn dark). Matched on screen: 0, 1, 2, 3, 5, 11, 15, 18, 30, 31, 32, 44, 54 (action 21 = bus-only
     * lane, sent as straight). Actions 13 and 22-25 are special lanes with unknown arrows and withhold the whole
     * row: never send a wrong lane.
     */
    internal fun lanesOf(
        cells: List<LaneCell>,
        maneuverType: Int?,
    ): List<RouteGuidanceUpdate.Lane> {
        if (cells.isEmpty()) return emptyList()
        val wanted = maneuverType?.let { directionOf(it) }
        return cells.map { cell ->
            val (action, highlighted) = LANE_ICONS[cell.code] ?: return emptyList()
            val directions = LANE_ARROWS[action] ?: return emptyList()
            val preferred =
                when {
                    highlighted == null -> null
                    highlighted != action -> SINGLE_ARROW[highlighted]
                    directions.size == 1 -> directions[0]
                    wanted != null && wanted in directions -> wanted
                    else -> null
                }
            RouteGuidanceUpdate.Lane(directions, preferred)
        }
    }

    private fun directionOf(type: Int): Int? =
        when (type) {
            RouteGuidanceUpdate.TYPE_LEFT, RouteGuidanceUpdate.TYPE_SHARP_LEFT, RouteGuidanceUpdate.TYPE_SLIGHT_LEFT -> -90
            RouteGuidanceUpdate.TYPE_RIGHT, RouteGuidanceUpdate.TYPE_SHARP_RIGHT, RouteGuidanceUpdate.TYPE_SLIGHT_RIGHT -> 90
            RouteGuidanceUpdate.TYPE_STRAIGHT -> 0
            RouteGuidanceUpdate.TYPE_U_TURN -> -180
            else -> null
        }

    /** Picture index -> (lane action, highlighted action or null). */
    private val LANE_ICONS: Map<Int, Pair<Int, Int?>> =
        mapOf(
            0 to (0 to null),
            1 to (1 to null),
            2 to (2 to null),
            3 to (3 to null),
            4 to (4 to null),
            5 to (5 to null),
            6 to (6 to null),
            7 to (7 to null),
            8 to (8 to null),
            9 to (9 to null),
            10 to (10 to null),
            11 to (11 to null),
            12 to (12 to null),
            13 to (13 to null),
            14 to (14 to null),
            15 to (0 to 0),
            16 to (1 to 1),
            17 to (2 to 2),
            18 to (3 to 3),
            19 to (4 to 4),
            20 to (5 to 5),
            21 to (6 to 6),
            22 to (7 to 7),
            23 to (8 to 8),
            24 to (9 to 9),
            25 to (10 to 10),
            26 to (11 to 11),
            27 to (12 to 12),
            28 to (13 to 13),
            29 to (14 to 14),
            30 to (2 to 0),
            31 to (2 to 1),
            32 to (4 to 0),
            33 to (4 to 3),
            34 to (6 to 1),
            35 to (6 to 3),
            36 to (7 to 0),
            37 to (7 to 1),
            38 to (7 to 3),
            39 to (9 to 0),
            40 to (9 to 5),
            41 to (10 to 0),
            42 to (10 to 8),
            43 to (11 to 1),
            44 to (11 to 5),
            45 to (12 to 3),
            46 to (12 to 8),
            47 to (14 to 1),
            48 to (14 to 5),
            49 to (16 to null),
            50 to (17 to null),
            51 to (18 to null),
            52 to (19 to null),
            53 to (20 to null),
            54 to (21 to null),
            55 to (23 to null),
            56 to (16 to 16),
            57 to (17 to 17),
            58 to (18 to 18),
            59 to (19 to 19),
            60 to (20 to 20),
            61 to (21 to 21),
            62 to (23 to 23),
            63 to (0 to 0),
            64 to (1 to 1),
            65 to (3 to 3),
            66 to (5 to 5),
            67 to (8 to 8),
            68 to (13 to 13),
            69 to (21 to 21),
            70 to (23 to 23),
            71 to (16 to 0),
            72 to (16 to 1),
            73 to (16 to 5),
            74 to (17 to 3),
            75 to (17 to 5),
            76 to (18 to 1),
            77 to (18 to 3),
            78 to (18 to 5),
            79 to (19 to 0),
            80 to (19 to 3),
            81 to (19 to 5),
            82 to (20 to 1),
            83 to (20 to 8),
            85 to (25 to 25),
            88 to (24 to 24),
            89 to (22 to 22),
        )

    private val SINGLE_ARROW = mapOf(0 to 0, 1 to -90, 3 to 90, 5 to -180, 8 to 180)

    /** Lane action -> arrows, angles as [LaneIcon] reads them (-90 left, 90 right, -180 / 180 U-turn left / right). */
    private val LANE_ARROWS =
        mapOf(
            0 to listOf(0),
            1 to listOf(-90),
            2 to listOf(0, -90),
            3 to listOf(90),
            4 to listOf(0, 90),
            5 to listOf(-180),
            6 to listOf(-90, 90),
            7 to listOf(0, -90, 90),
            8 to listOf(180),
            9 to listOf(0, -180),
            10 to listOf(0, 180),
            11 to listOf(-90, -180),
            12 to listOf(90, 180),
            14 to listOf(-90, -180),
            16 to listOf(0, -90, -180),
            17 to listOf(90, -180),
            18 to listOf(-90, 90, -180),
            19 to listOf(0, 90, -180),
            20 to listOf(-90, 180),
            21 to listOf(0),
        )

    /** Amap ICON -> (iAP2 ManeuverType, JunctionType). Unknown values stay null (never guessed). */
    internal fun maneuverOf(icon: Int?): Pair<Int, Int?>? =
        when (icon) {
            2 -> RouteGuidanceUpdate.TYPE_LEFT to RouteGuidanceUpdate.JUNCTION_INTERSECTION
            3 -> RouteGuidanceUpdate.TYPE_RIGHT to RouteGuidanceUpdate.JUNCTION_INTERSECTION
            4 -> RouteGuidanceUpdate.TYPE_SLIGHT_LEFT to RouteGuidanceUpdate.JUNCTION_INTERSECTION
            5 -> RouteGuidanceUpdate.TYPE_SLIGHT_RIGHT to RouteGuidanceUpdate.JUNCTION_INTERSECTION
            6 -> RouteGuidanceUpdate.TYPE_SHARP_LEFT to RouteGuidanceUpdate.JUNCTION_INTERSECTION
            7 -> RouteGuidanceUpdate.TYPE_SHARP_RIGHT to RouteGuidanceUpdate.JUNCTION_INTERSECTION
            8, 19 -> RouteGuidanceUpdate.TYPE_U_TURN to RouteGuidanceUpdate.JUNCTION_INTERSECTION
            9 -> RouteGuidanceUpdate.TYPE_STRAIGHT to RouteGuidanceUpdate.JUNCTION_INTERSECTION
            11 -> RouteGuidanceUpdate.TYPE_ENTER_ROUNDABOUT to RouteGuidanceUpdate.JUNCTION_ROUNDABOUT
            12 -> RouteGuidanceUpdate.TYPE_EXIT_ROUNDABOUT to RouteGuidanceUpdate.JUNCTION_ROUNDABOUT
            15 -> RouteGuidanceUpdate.TYPE_ARRIVE to null
            else -> null
        }

    /** Display string is the number only: receivers append the unit themselves. */
    internal fun distanceOf(meters: Long): RouteGuidanceUpdate.Distance =
        if (meters >= 1000) {
            RouteGuidanceUpdate.Distance(meters, "%.1f".format(java.util.Locale.ROOT, meters / 1000.0), RouteGuidanceUpdate.UNIT_KM)
        } else {
            RouteGuidanceUpdate.Distance(meters, "$meters", RouteGuidanceUpdate.UNIT_METERS)
        }

    /** Amap sends some numbers as int and others as String depending on version; accept both. */
    private fun Bundle.intOrNull(key: String): Int? =
        @Suppress("DEPRECATION")
        when (val value = get(key)) {
            is Int -> value
            is Long -> value.toInt()
            is String -> value.trim().toIntOrNull()
            else -> null
        }
}
