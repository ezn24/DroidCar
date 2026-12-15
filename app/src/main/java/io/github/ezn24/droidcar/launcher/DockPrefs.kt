package io.github.ezn24.droidcar.launcher

import android.content.Context

/**
 * Dock appearance preferences (persisted in SharedPreferences + listener notification).
 *
 *  - scrimOpacity: dock scrim strength 0..100 (% black; 0 = wallpaper clearly visible, 100 = fully black)
 *  - blur: background Gaussian blur strength 0..100 (0 = no blur; mapped to the RenderEffect blur radius)
 *
 * Listeners are called on the main thread (triggered while the settings slider is dragged), and DockActivity re-renders immediately.
 */
object DockPrefs {
    private const val PREFS_NAME = "settings"
    private const val KEY_SCRIM = "dockScrimOpacity"
    private const val KEY_BLUR = "dockBlur"
    private const val KEY_WIDTH = "dockWidthPercent"

    /** Default scrim strength (%). */
    const val DEFAULT_SCRIM = 20

    /**
     * Bar width scale (50-100, step 5; default 100). Thickness pixels and the dock display density are **multiplied together** -
     * the dp layout of the content is unchanged but rendered into fewer pixels, so the whole dock (icons / clock / text) narrows
     * proportionally.
     * **Takes effect on the next connection only** (the dock virtual display is created with the size/density at session setup,
     * unlike scrim/blur which apply live).
     */
    const val WIDTH_MIN = 50
    const val WIDTH_MAX = 100
    const val WIDTH_STEP = 5
    const val WIDTH_DEFAULT = 100

    fun widthPercent(context: Context): Int =
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_WIDTH, WIDTH_DEFAULT)
            .coerceIn(WIDTH_MIN, WIDTH_MAX)

    fun setWidthPercent(
        context: Context,
        percent: Int,
    ) {
        val changed = widthPercent(context) != percent.coerceIn(WIDTH_MIN, WIDTH_MAX)
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_WIDTH, percent.coerceIn(WIDTH_MIN, WIDTH_MAX))
            .apply()
        // A running session rebuilds its car screen at once (user request 2026-12-06)
        if (changed) VirtualLauncher.requestRelayout("dock size")
    }

    /** Default blur strength (%). */
    const val DEFAULT_BLUR = 40

    private val listeners = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // ---- Clock and status icons (user request 2026-12-10) ----

    const val SIZE_MIN = 60
    const val SIZE_MAX = 160
    const val SIZE_STEP = 10

    /** Where the clock and status icons sit: at the start (top of a side dock, left of a bottom bar) or the end. */
    enum class StatusPlace { AUTO, START, END }

    private const val KEY_CLOCK_SIZE = "dockClockSize"
    private const val KEY_ICON_SIZE = "dockIconSize"
    private const val KEY_SHOW_CLOCK = "dockShowClock"
    private const val KEY_SHOW_SIGNAL = "dockShowSignal"
    private const val KEY_SHOW_BATTERY = "dockShowBattery"
    private const val KEY_STATUS_PLACE = "dockStatusPlace"
    private const val KEY_SHOW_WIFI = "dockShowWifi"
    private const val KEY_FLOATING = "dockFloating"

    /** Wi-Fi icon beside the signal dots (removed 2026-12-07, back as a choice 2026-12-10). */
    fun showWifi(context: Context): Boolean = prefs(context).getBoolean(KEY_SHOW_WIFI, true)

    fun setShowWifi(
        context: Context,
        show: Boolean,
    ) = putAndNotify(context) { putBoolean(KEY_SHOW_WIFI, show) }

    /** Floating dock: a rounded panel inside the strip like CarPlay's iOS 26 dock (off = the full strip). */
    fun rightHandDrive(context: Context): Boolean = prefs(context).getBoolean("rightHandDrive", false)

    fun setRightHandDrive(
        context: Context,
        right: Boolean,
    ) {
        if (right == rightHandDrive(context)) return
        putAndNotify(context) { putBoolean("rightHandDrive", right) }
        if (!VirtualLauncher.dockAtBottom) VirtualLauncher.requestRelayout("dock side")
    }

    fun floating(context: Context): Boolean = prefs(context).getBoolean(KEY_FLOATING, false)

    fun setFloating(
        context: Context,
        on: Boolean,
    ) = putAndNotify(context) { putBoolean(KEY_FLOATING, on) }

    fun clockSize(context: Context): Int = prefs(context).getInt(KEY_CLOCK_SIZE, 100).coerceIn(SIZE_MIN, SIZE_MAX)

    fun iconSize(context: Context): Int = prefs(context).getInt(KEY_ICON_SIZE, 100).coerceIn(SIZE_MIN, SIZE_MAX)

    fun showClock(context: Context): Boolean = prefs(context).getBoolean(KEY_SHOW_CLOCK, true)

    fun showSignal(context: Context): Boolean = prefs(context).getBoolean(KEY_SHOW_SIGNAL, true)

    fun showBattery(context: Context): Boolean = prefs(context).getBoolean(KEY_SHOW_BATTERY, true)

    fun statusPlace(context: Context): StatusPlace =
        runCatching { StatusPlace.valueOf(prefs(context).getString(KEY_STATUS_PLACE, null) ?: "AUTO") }.getOrDefault(StatusPlace.AUTO)

    /**
     * Clock and status icons are placed on their own, and a side dock and a bottom dock have their own settings (user request
     * 2026-12-10; one shared choice for both forms and both items before). true = the start: top of a side dock, left of a
     * bottom one. Defaults match the layouts: both at the top of a side dock, both on the right of a bottom one.
     */
    enum class DockItem(
        val key: String,
        val defaultStart: Boolean,
    ) {
        SIDE_CLOCK("dockSideClockStart", true),
        SIDE_STATUS("dockSideStatusStart", true),
        BAR_CLOCK("dockBarClockStart", false),
        BAR_STATUS("dockBarStatusStart", false),
    }

    fun atStart(
        context: Context,
        item: DockItem,
    ): Boolean = prefs(context).getBoolean(item.key, item.defaultStart)

    fun setAtStart(
        context: Context,
        item: DockItem,
        start: Boolean,
    ) = putAndNotify(context) { putBoolean(item.key, start) }

    fun setClockSize(
        context: Context,
        percent: Int,
    ) = putAndNotify(context) { putInt(KEY_CLOCK_SIZE, percent.coerceIn(SIZE_MIN, SIZE_MAX)) }

    fun setIconSize(
        context: Context,
        percent: Int,
    ) = putAndNotify(context) { putInt(KEY_ICON_SIZE, percent.coerceIn(SIZE_MIN, SIZE_MAX)) }

    fun setShowClock(
        context: Context,
        show: Boolean,
    ) = putAndNotify(context) { putBoolean(KEY_SHOW_CLOCK, show) }

    fun setShowSignal(
        context: Context,
        show: Boolean,
    ) = putAndNotify(context) { putBoolean(KEY_SHOW_SIGNAL, show) }

    fun setShowBattery(
        context: Context,
        show: Boolean,
    ) = putAndNotify(context) { putBoolean(KEY_SHOW_BATTERY, show) }

    fun setStatusPlace(
        context: Context,
        place: StatusPlace,
    ) = putAndNotify(context) { putString(KEY_STATUS_PLACE, place.name) }

    private fun putAndNotify(
        context: Context,
        block: android.content.SharedPreferences.Editor.() -> Unit,
    ) {
        prefs(context).edit().apply(block).apply()
        notifyListeners()
    }

    fun scrimOpacity(context: Context): Int = prefs(context).getInt(KEY_SCRIM, DEFAULT_SCRIM).coerceIn(0, 100)

    fun blur(context: Context): Int = prefs(context).getInt(KEY_BLUR, DEFAULT_BLUR).coerceIn(0, 100)

    fun setScrimOpacity(
        context: Context,
        value: Int,
    ) {
        prefs(context).edit().putInt(KEY_SCRIM, value.coerceIn(0, 100)).apply()
        notifyListeners()
    }

    fun setBlur(
        context: Context,
        value: Int,
    ) {
        prefs(context).edit().putInt(KEY_BLUR, value.coerceIn(0, 100)).apply()
        notifyListeners()
    }

    private fun notifyListeners() {
        listeners.forEach { runCatching { it() } }
    }
}
