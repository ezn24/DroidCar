package io.github.ezn24.droidcar.launcher.settings

import android.content.Context
import io.github.ezn24.droidcar.airplay.VisibleArea
import io.github.ezn24.droidcar.assist.AssistantMode
import io.github.ezn24.droidcar.assist.assistantMode
import io.github.ezn24.droidcar.launcher.SafetyMode
import io.github.ezn24.droidcar.launcher.ScreenSafety

/**
 * "Display" panel preferences: resolution scale and target frame rate of the video stream / virtual displays.
 *
 * - Resolution scale (30%-160%): the stream canvas and virtual displays are generated as a percentage of the head unit's advertised
 * resolution,
 *   with density scaled in step (logical layout unchanged, only the pixel count changes). **Takes effect on the next connection only** -
 *   the encoder and all virtual displays are created with the size at session setup, so changing it at runtime is meaningless.
 * - Frame rate (30/60): upper bound of the compositor's output cadence, switchable live at runtime.
 *
 * Runtime stats use the active compositor target, limited by the current receiver.
 */
object DisplayPrefs {
    const val SCALE_MIN = 30
    const val SCALE_MAX = 160
    const val SCALE_STEP = 5
    const val SCALE_DEFAULT = 100

    const val COVERED_MAX = 30
    const val COVERED_TOP = "covered_top"
    const val COVERED_BOTTOM = "covered_bottom"
    const val COVERED_LEFT = "covered_left"
    const val COVERED_RIGHT = "covered_right"

    internal val safetyKeys =
        listOf(
            COVERED_TOP,
            COVERED_BOTTOM,
            COVERED_LEFT,
            COVERED_RIGHT,
            "corner_tl",
            "corner_tr",
            "corner_bl",
            "corner_br",
        )

    internal fun safety(context: Context): ScreenSafety {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val v = safetyKeys.map { covered(context, it) }
        val fallback = if (v.any { it > 0 }) SafetyMode.MANUAL else SafetyMode.AUTO
        val mode = SafetyMode.entries.getOrNull(prefs.getInt("safety_mode", fallback.ordinal)) ?: fallback
        return ScreenSafety(mode, VisibleArea.Insets(v[2], v[0], v[3], v[1]), v.drop(4))
    }

    internal fun safetyMode(
        context: Context,
        index: Int,
    ) {
        if (index !in SafetyMode.entries.indices || safety(context).mode.ordinal == index) return
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .putInt("safety_mode", index)
            .apply()
        io.github.ezn24.droidcar.launcher.VirtualLauncher
            .requestRelayout("screen safety")
    }

    internal fun maxMargin(side: String) = if (side.startsWith("corner_")) 100 else COVERED_MAX

    fun covered(
        context: Context,
        side: String,
    ): Int = context.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt(side, 0).coerceIn(0, maxMargin(side))

    fun setCovered(
        context: Context,
        side: String,
        percent: Int,
    ) {
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .putInt("safety_mode", SafetyMode.MANUAL.ordinal)
            .putInt(side, percent.coerceIn(0, maxMargin(side)))
            .apply()
        io.github.ezn24.droidcar.launcher.VirtualLauncher
            .requestRelayout("covered edges")
    }

    /** Upper limit; the session uses min(this, head unit /info maxFPS), so 60 = follow the head unit. */
    const val FPS_DEFAULT = 60

    /**
     * Head-unit notifications show only these apps (package names); empty set = all apps. Independent of which apps the desktop shows - a
     * separate list.
     */
    fun notificationApps(context: Context): Set<String> =
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .getStringSet("notificationApps", emptySet())
            .orEmpty()
            .toSet()

    fun setNotificationApps(
        context: Context,
        packages: Set<String>,
    ) {
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .putStringSet("notificationApps", packages)
            .apply()
    }

    /** Push head-unit-side audio on connect (switch on the connection page; replaces the per-connection dialog). */

    /** Press play when a car session's audio comes up (off by default). */
    fun autoPlayOnConnect(context: Context): Boolean =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("autoPlayOnConnect", false)

    fun setAutoPlayOnConnect(
        context: Context,
        enabled: Boolean,
    ) {
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("autoPlayOnConnect", enabled)
            .apply()
    }

    fun carAudio(context: Context): Boolean = context.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("carAudio", true)

    fun setCarAudio(
        context: Context,
        enabled: Boolean,
    ) {
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("carAudio", enabled)
            .apply()
    }

    /**
     * Whether to keep waiting for the head unit to reconnect after it disconnects on its own (default no: shut down Bluetooth / hotspot
     * directly).
     */
    fun waitForReconnect(context: Context): Boolean =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("waitForReconnect", false)

    fun setWaitForReconnect(
        context: Context,
        enabled: Boolean,
    ) {
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("waitForReconnect", enabled)
            .apply()
    }

    fun hideNotificationText(context: Context): Boolean =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("hideNotificationText", false)

    fun setHideNotificationText(
        context: Context,
        hidden: Boolean,
    ) {
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("hideNotificationText", hidden)
            .apply()
        io.github.ezn24.droidcar.notifications.NotificationBannerController
            .clear()
    }

    fun showCarNotifications(context: Context): Boolean =
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .getBoolean("showCarNotifications", false)

    fun setShowCarNotifications(
        context: Context,
        enabled: Boolean,
    ) {
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("showCarNotifications", enabled)
            .apply()
        if (!enabled) {
            io.github.ezn24.droidcar.notifications.NotificationBannerController
                .clear()
        }
    }

    /**
     * Narrow-screen dashboard layout preference (PREF_* of [io.github.ezn24.droidcar.render.DashLayout]; default side-by-side; ignored
     * on wide screens). Takes effect on the next connection.
     */
    fun dashboardLayout(context: Context): String =
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .getString("dashboardLayout", io.github.ezn24.droidcar.render.DashLayout.PREF_DOCK_BOTTOM)
            ?: io.github.ezn24.droidcar.render.DashLayout.PREF_DOCK_BOTTOM

    val mapShares = listOf(0, 80, 75, 70, 65, 60)

    fun fixedMapFraction(percent: Int): Float? = percent.takeIf { it != 0 && it in mapShares }?.div(100f)

    fun mapShare(context: Context): Int =
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .getInt("dashboardMapShare", 0)
            .takeIf { it in mapShares } ?: 0

    fun shareLabels(auto: String) = mapShares.map { if (it == 0) auto else "$it : ${100 - it}" }

    fun setMapShare(
        context: Context,
        percent: Int,
    ) {
        if (percent !in mapShares) return
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .putInt("dashboardMapShare", percent)
            .apply()
        io.github.ezn24.droidcar.launcher.VirtualLauncher
            .applyMapShare()
    }

    fun setDashboardLayout(
        context: Context,
        value: String,
    ) {
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .putString("dashboardLayout", value)
            .apply()
        // A running session rebuilds its car screen at once when the layout really changes on this canvas (wide
        // head units ignore the choice) (user request 2026-12-06)
        val launcher = io.github.ezn24.droidcar.launcher.VirtualLauncher
        val w = launcher.streamWidthPx
        val h = launcher.streamHeightPx
        if (w > 0 &&
            h > 0 &&
            io.github.ezn24.droidcar.render.DashLayout
                .resolve(value, w, h) != launcher.dashLayout
        ) {
            launcher.requestRelayout("dashboard layout")
        }
    }

    /**
     * Clarity first (default off): encode with H.264 High profile (8x8 transform, sharper text edges at the same bitrate).
     * Some head-unit decoders may not accept High (Audi DELPHI shows a black screen on a level mismatch), so it defaults off and takes
     * effect on the next connection;
     * adapter-box mode is always Baseline and unaffected by this switch.
     */
    fun clarityFirst(context: Context): Boolean =
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .getBoolean("clarityFirst", false)

    fun setClarityFirst(
        context: Context,
        enabled: Boolean,
    ) {
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("clarityFirst", enabled)
            .apply()
    }

    /**
     * HEVC (H.265, experimental, default off): use H.265 when the receiver declares hevcInfo in /info and SETUP accepts "hevc";
     * saves roughly 30-50% bitrate at the same quality. Verified only on the CarPlayStation test bench; real-car (next-generation CarPlay)
     * behavior is unverified;
     * receivers that do not support it are unaffected. Takes effect on the next connection.
     */
    fun hevc(context: Context): Boolean =
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            // On by default (2026-11-26): HEVC is used only when the head unit declares it (/info hevcInfo + SETUP
            // enabledFeatures), so the setting now means "allow"; turning it off forces H.264
            .getBoolean("hevc", true)

    fun setHevc(
        context: Context,
        enabled: Boolean,
    ) {
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("hevc", enabled)
            .apply()
    }

    internal fun assistMode(context: Context): AssistantMode {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        return assistantMode(
            prefs.getString("assistMode", null),
            if (prefs.contains("showAssistOverlay")) prefs.getBoolean("showAssistOverlay", false) else null,
        )
    }

    internal fun setAssistMode(
        context: Context,
        mode: AssistantMode,
    ) {
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .putString("assistMode", mode.name)
            .apply()
        io.github.ezn24.droidcar.assist.AssistOverlayController
            .onPrefChanged(context)
    }

    /** On some ROMs playback capture is affected by the media stream volume, so global muting is off by default. */
    fun mutePhoneAudio(context: Context): Boolean =
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .getBoolean("mutePhoneAudio", false)

    fun setMutePhoneAudio(
        context: Context,
        enabled: Boolean,
    ) {
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("mutePhoneAudio", enabled)
            .apply()
    }

    /**
     * Default touch move-injection throttle (ms): 0 = off by default; raise it in the "Display" panel experimentally if interaction lags.
     */
    const val MOVE_THROTTLE_DEFAULT = 0
    const val MOVE_THROTTLE_MAX = 48

    /** Default for real screen-off on connect (physical panel powered down). */
    // Default **off** (user request 2026-10-24): cutting the panel as soon as it connects is too aggressive for most people;
    // those who want it turn it on manually in Settings -> Display (the switch stays, only the default changed)
    const val SCREEN_OFF_DEFAULT = false

    /** Default for the raw HID report log: off (turn on temporarily while calibrating key mappings, to avoid log spam). */
    const val HID_RAW_LOG_DEFAULT = false

    private const val PREFS_NAME = "settings"
    private const val KEY_SCALE = "display_scale_percent"
    private const val KEY_FPS = "display_fps"
    private const val KEY_MOVE_THROTTLE = "move_throttle_ms"
    private const val KEY_SCREEN_OFF = "screen_off_on_connect"
    private const val KEY_HID_RAW_LOG = "hid_raw_log"

    /**
     * Raw HID report log (for key-mapping calibration): when on, every `hidSendReport` frame writes a line
     * `HID-RAW: uuid=... bytes=...` to the main log, to compare against the bytes when a given key is pressed.
     */
    fun hidRawLog(context: Context): Boolean =
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_HID_RAW_LOG, HID_RAW_LOG_DEFAULT)

    fun setHidRawLog(
        context: Context,
        enabled: Boolean,
    ) {
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_HID_RAW_LOG, enabled)
            .apply()
        io.github.ezn24.droidcar.input.HidNavigation.rawLogEnabled = enabled
    }

    /**
     * Real screen-off on connect: after the session is set up, power the physical panel down in hardware (same as scrcpy `-S`);
     * the system stays awake and virtual displays keep rendering; when off, only the dim curtain is used.
     * Toggling takes effect immediately during a session (see SessionController.applyScreenOffPreference).
     */
    fun screenOffOnConnect(context: Context): Boolean =
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SCREEN_OFF, SCREEN_OFF_DEFAULT)

    fun setScreenOffOnConnect(
        context: Context,
        enabled: Boolean,
    ) {
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SCREEN_OFF, enabled)
            .apply()
    }

    /** Stream resolution scale percent (30-160, step 5; default 100). */
    fun scalePercent(context: Context): Int =
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_SCALE, SCALE_DEFAULT)
            .coerceIn(SCALE_MIN, SCALE_MAX)

    fun setScalePercent(
        context: Context,
        percent: Int,
    ) {
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_SCALE, percent.coerceIn(SCALE_MIN, SCALE_MAX))
            .apply()
    }

    /** Target frame rate (30/60; drives the compositor's output cadence, switching at runtime takes effect live). */
    fun fps(context: Context): Int =
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_FPS, FPS_DEFAULT)

    fun setFps(
        context: Context,
        fps: Int,
    ) {
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_FPS, if (fps >= 60) 60 else 30)
            .apply()
    }

    /** Touch move-injection throttle (ms; 0 = off). */
    fun moveThrottleMs(context: Context): Int =
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_MOVE_THROTTLE, MOVE_THROTTLE_DEFAULT)
            .coerceIn(0, MOVE_THROTTLE_MAX)

    fun setMoveThrottleMs(
        context: Context,
        ms: Int,
    ) {
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_MOVE_THROTTLE, ms.coerceIn(0, MOVE_THROTTLE_MAX))
            .apply()
    }
}
