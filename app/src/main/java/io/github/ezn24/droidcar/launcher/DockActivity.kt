package io.github.ezn24.droidcar.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.ui.WallpaperStore
import io.github.ezn24.droidcar.util.Bg

/**
 * CarPlay dock (separate virtual display: clock / battery / running apps / back to desktop).
 *
 * Two forms (layouts in res/layout):
 *  - Landscape head unit: dock is a left vertical strip -> activity_dock_sidebar.xml (clock on top, home at the bottom)
 *  - Portrait head unit: dock is a bottom bar -> activity_dock_bar.xml (home | apps in a row | time/battery)
 * The form is decided by the dock virtual display's own size (strip: height>width; bar: width>height), so it aligns with the head-unit
 * orientation automatically.
 */
class DockActivity : AppCompatActivity() {
    private var appsContainer: LinearLayout? = null
    private var clockView: TextView? = null
    private var batteryView: io.github.ezn24.droidcar.ui.BatteryGlyphView? = null
    private var statusView: io.github.ezn24.droidcar.ui.StatusGlyphsView? = null

    /** Cellular signal callback (SignalStrengthsListener needs no permission). */
    private val signalCallback =
        object :
            android.telephony.TelephonyCallback(),
            android.telephony.TelephonyCallback.SignalStrengthsListener {
            override fun onSignalStrengthsChanged(signalStrength: android.telephony.SignalStrength) {
                statusView?.setCellLevel(cellLevelOf(signalStrength.level))
            }
        }

    /** With no SIM / not ready, dim the whole row of signal dots (-1). */
    private fun cellLevelOf(level: Int): Int {
        val tm = getSystemService(android.telephony.TelephonyManager::class.java) ?: return -1
        return if (tm.simState == android.telephony.TelephonyManager.SIM_STATE_READY) level else -1
    }

    private var barForm = false

    /**
     * Current multiplier over the design baseline density (420dpi). The dock display density is sent by SessionController proportionally
     * to the canvas short side
     * (Audi 1160x540 -> 420 unchanged; test bench 2320x1080 -> 840, dock and text/icons all x2).
     * Layout XML uses dp and scales with density automatically; font size / blur radius etc. are set in code as "design px x this
     * multiplier",
     * so dock content keeps the canvas proportion on high-resolution head units (2026-10-17 fix for "looks small at high resolution").
     */
    private val designScale: Float
        get() = resources.displayMetrics.densityDpi / 420f

    private val refreshListener: () -> Unit = { runOnUiThread { refresh() } }

    private val pollHandler = Handler(Looper.getMainLooper())
    private val pollRunnable =
        object : Runnable {
            override fun run() {
                refresh()
                // Safety net only: the running-apps listener already refreshes on every change (this was every 3 s)
                pollHandler.postDelayed(this, 30_000)
            }
        }

    private val clockHandler = Handler(Looper.getMainLooper())
    private val clockTicker =
        object : Runnable {
            override fun run() {
                // No seconds shown (user request): align refresh to the next minute boundary, no useless redraws within the minute
                clockView?.text =
                    android.text.format.DateFormat
                        .format("HH:mm", System.currentTimeMillis())
                clockView?.let { fitClockText(it) }
                val now = System.currentTimeMillis()
                clockHandler.postDelayed(this, 60_000L - now % 60_000L + 80L)
            }
        }

    /** Wallpaper background (slice of the full-stream canvas, same source and path as the desktop - pixel-continuous at the seam). */
    private var wallpaperView: ImageView? = null
    private var wallpaperShownVersion = -1L

    /** Wallpaper change listener (WallpaperStore main-thread callback; decoding is moved to a background thread by this class). */
    private val wallpaperListener = { _: Long -> refreshWallpaperIfChanged() }

    /** Dock appearance preference listener (the settings slider takes effect live). */
    private val dockPrefsListener: () -> Unit = { runOnUiThread { applyDockPrefs() } }

    private val batteryReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) = updateBattery(intent)
        }

    /** Choosable items for the knob, in screen order: home / dashboard button, then the running apps. */
    fun focusViews(): List<android.view.View> {
        val items = ArrayList<android.view.View>()
        findViewById<android.view.View>(R.id.dockHome)?.let { items += it }
        appsContainer?.let { container ->
            for (i in 0 until container.childCount) container.getChildAt(i).takeIf { it.isClickable }?.let { items += it }
        }
        findViewById<android.view.View>(R.id.dockVolume)?.let { items += it }
        return items
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = this
        barForm = VirtualLauncher.dockAtBottom
        // Glass mode needs an alpha channel in the dock's surface (the compositor draws the live blurred backdrop under it)
        window.setFormat(android.graphics.PixelFormat.TRANSLUCENT)
        setContentView(if (barForm) R.layout.activity_dock_bar else R.layout.activity_dock_sidebar)
        // Only the content row keeps out of the car's safe-area band: the wallpaper slice and the tint fill the whole dock
        // window, so the strip reaches the screen edge like CarPlay's sidebar (the compositor draws its plate there too).
        val safe = safeInsets()
        if (safe != ControlInsets()) {
            contentRow()?.let { row ->
                row.setPadding(
                    row.paddingLeft + safe.left,
                    row.paddingTop + safe.top,
                    row.paddingRight + safe.right,
                    row.paddingBottom + safe.bottom,
                )
            }
        }

        clockView = findViewById(R.id.dockClock)
        batteryView = findViewById(R.id.dockBattery)
        statusView = findViewById(R.id.dockStatus)
        appsContainer = findViewById(R.id.dockApps)
        (appsContainer?.parent as? View)?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> appsContainer?.post { centerApps() } }
        wallpaperView = findViewById(R.id.dockWallpaper)
        findViewById<ImageView>(R.id.dockHome).apply {
            setOnClickListener { Bg.run("dock-home") { VirtualLauncher.onHomePressed() } }
            // Icon follows the mode: dashboard active = house (tap returns to desktop); otherwise = grid (tap enters the dashboard).
            // In an app and on the desktop it is the grid in both cases - the action is "enter the dashboard" either way, so the semantics
            // stay consistent.
            val home = this
            dashboardListener = { dashboard ->
                runOnUiThread {
                    home.setImageResource(
                        if (dashboard) R.drawable.ic_dock_home else R.drawable.ic_dock_dashboard,
                    )
                }
            }
            dashboardListener?.let(VirtualLauncher::addDashboardListener)
            setImageResource(
                if (VirtualLauncher.dashboardMode) R.drawable.ic_dock_home else R.drawable.ic_dock_dashboard,
            )
        }

        findViewById<ImageView>(R.id.dockVolume)?.let { button ->
            // Media and volume card sliding out from under the dock (MediaCard; was a panel swapped into the app row)
            button.setOnClickListener { MediaCard.toggle(VirtualLauncher.dockViewRect(button), barForm) }
        }

        VirtualLauncher.addRunningAppsListener(refreshListener)
        pollHandler.postDelayed(pollRunnable, 3_000)
        clockHandler.post(clockTicker)
        // Font sizes are set as "design px x designScale" (not in XML: on the Honor ROM autoSize does not
        // work for the narrow dock, so the clock still has to be shrunk by hand from the measured width after layout - see fitClockText;
        // 13/22 are prototype values)
        applyStatusPrefs()
        startStatusTracking()
        clockView?.post { fitClockText(clockView!!) }
        setupWallpaper()
        // Register change notification + reconcile once immediately (covers changes before registration - events are not replayed)
        WallpaperStore
            .addListener(wallpaperListener)
        refreshWallpaperIfChanged()
        // Dock appearance (scrim/blur): apply the current value + listen for settings changes
        DockPrefs.addListener(dockPrefsListener)
        applyDockPrefs()
        // System protected broadcast: ACTION_BATTERY_CHANGED is sticky, so registering backfills the current level
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }

    /** Removed in onDestroy: the launcher's listener list lives as long as the process, so each session leaked its dock. */
    private var dashboardListener: ((Boolean) -> Unit)? = null

    companion object {
        /** The dock on the car (knob focus reads its items). */
        @Volatile
        var current: DockActivity? = null

        /** The compositor started a dock morph toward [target] (DualDisplayComposer.onDockMorph): shift the content with it. */
        fun morphTo(target: Float) {
            val dock = current ?: return
            dock.runOnUiThread { dock.contentRow()?.let { dock.animateShift(it, target) } }
        }

        /** Closes the volume popup; false = it was not open. Any thread. */
        fun closeVolume(): Boolean {
            val open = MediaCard.isOpen()
            MediaCard.hide()
            return open
        }

        /** Dock app icons in stream coordinates by package (an app closing on Home shrinks into its dock icon). */
        @Volatile
        private var iconRects: Map<String, android.graphics.RectF> = emptyMap()

        @Volatile
        private var iconOwner: DockActivity? = null

        fun iconRect(pkg: String): android.graphics.RectF? = iconRects[pkg]

        /** Clock size in the bottom bar, design px (the side strip's is 22 at most). */
        private const val BAR_CLOCK_PX = 34f
    }

    override fun onDestroy() {
        if (current === this) current = null
        if (!isChangingConfigurations) VirtualLauncher.onCarActivityDestroyed(dock = true)
        shiftAnimator?.cancel()
        VirtualLauncher.removeRunningAppsListener(refreshListener)
        if (iconOwner === this) iconRects = emptyMap()
        dashboardListener?.let(VirtualLauncher::removeDashboardListener)
        dashboardListener = null
        pollHandler.removeCallbacksAndMessages(null)
        clockHandler.removeCallbacks(clockTicker)
        WallpaperStore
            .removeListener(wallpaperListener)
        DockPrefs.removeListener(dockPrefsListener)
        runCatching { unregisterReceiver(batteryReceiver) }
        runCatching {
            getSystemService(android.telephony.TelephonyManager::class.java)?.unregisterTelephonyCallback(signalCallback)
        }
        runCatching { getSystemService(android.net.ConnectivityManager::class.java)?.unregisterNetworkCallback(wifiCallback) }
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    /**
     * Wallpaper slice: draws, inside the dock window, the part of the "full-stream canvas wallpaper" that this strip covers.
     * The dock virtual display is 1:1 with the stream (420dpi) and the canvas view = stream canvas size:
     *  - Sidebar (landscape head unit): left strip of the stream, offset (0, 0)
     *  - Bottom bar (portrait head unit): bottom strip of the stream, offset (0, -(appHeight))
     * The window must be opaque: with a translucent window the system composites the phone's own wallpaper onto this virtual display
     * (this once made the dock show the phone wallpaper, misaligned with the desktop wallpaper - root cause measured 2026-10-12).
     */
    private fun setupWallpaper() {
        val launcher = VirtualLauncher
        val streamW = launcher.streamWidthPx
        val streamH = launcher.streamHeightPx
        if (streamW <= 0 || streamH <= 0) return
        val view = wallpaperView ?: return
        val params = view.layoutParams as? FrameLayout.LayoutParams ?: return
        if (barForm) {
            params.topMargin = -(streamH - launcher.dockHeightPx)
        } else {
            params.leftMargin = 0
            params.topMargin = 0
        }
        params.width = streamW
        params.height = streamH
        view.layoutParams = params
        refreshWallpaperIfChanged()
    }

    /**
     * Applies the dock appearance preferences: scrim strength (black alpha of the scrim View) + background Gaussian blur
     * (RenderEffect, API 31+; radius in dock physical pixels, max 40px - multiplied by designScale
     * so the blur looks the same on high-resolution head units as on the Audi baseline).
     */

    /**
     * Clock and status icons as the driver set them (DockPrefs, user request 2026-12-10): sizes, which of clock / signal /
     * battery show, and whether the group sits at the start (top of the side strip, left of the bottom bar) or the end.
     */
    private fun applyStatusPrefs() {
        val clockScale = DockPrefs.clockSize(this) / 100f
        val iconScale = DockPrefs.iconSize(this) / 100f
        clockView?.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 22f * designScale * clockScale)
        // Battery icon height uses the same design baseline as the old percentage text (13 design px) and scales with the dock
        batteryView?.let { v ->
            v.layoutParams = v.layoutParams.apply { height = (21f * designScale * iconScale).toInt().coerceAtLeast(1) }
        }
        statusView?.let { v -> v.layoutParams = v.layoutParams.apply { height = (17f * designScale * iconScale).toInt().coerceAtLeast(1) } }
        clockView?.visibility = if (DockPrefs.showClock(this)) View.VISIBLE else View.GONE
        statusView?.visibility = if (DockPrefs.showSignal(this)) View.VISIBLE else View.GONE
        batteryView?.visibility = if (DockPrefs.showBattery(this)) View.VISIBLE else View.GONE
        placeStatus()
        clockView?.let { v -> v.post { fitClockText(v) } }
        wifiShown = DockPrefs.showWifi(this)
        if (!wifiShown) statusView?.setWifiLevel(-1) else wifiLevel?.let { statusView?.setWifiLevel(it) }
    }

    // ---- Floating dock (DockPrefs.floating, DockPanel): the compositor draws the panel and its morph ----

    private var scrimAlpha = 0

    /**
     * With the floating option the compositor draws the panel, its tint and rim and the morph to the strip beside a
     * full-screen app; the dock only keeps its content inside the pill, at one inset in both shapes, so nothing here
     * redraws or re-lays out during the morph. Without it the dock tints its strip as before.
     */
    private fun retargetFloat(
        @Suppress("UNUSED_PARAMETER") animate: Boolean,
    ) {
        val scrim = findViewById<View>(R.id.dockScrim) ?: return
        if (scrim.width <= 0) return
        val floating = DockPrefs.floating(this)
        scrim.background =
            if (floating) null else android.graphics.drawable.ColorDrawable(android.graphics.Color.argb(scrimAlpha, 0, 0, 0))
        // The pill sits inside the safe-area band (as the compositor draws it); the row's base padding already holds the band.
        val safe = safeInsets()
        val innerW = (scrim.width - safe.left - safe.right).coerceAtLeast(1)
        val innerH = (scrim.height - safe.top - safe.bottom).coerceAtLeast(1)
        val panel =
            io.github.ezn24.droidcar.render.DockPanel
                .rect(innerW, innerH, barForm, if (floating) 1f else 0f, VirtualLauncher.dockOnRight)
        contentRow()?.let { row ->
            val base =
                contentPadding
                    ?: intArrayOf(row.paddingLeft, row.paddingTop, row.paddingRight, row.paddingBottom).also { contentPadding = it }
            // Across the dock the content is padded evenly, so it is centred in the full strip beside an app; the pill is
            // off-centre in the strip (more room toward the screen edge), and the content follows it by translation only
            // (an inset fixed to the pill left the icons off-centre in the strip, user report 2026-12-10)
            val insetLeft = panel.left.toInt()
            val insetTop = panel.top.toInt()
            val insetRight = (innerW - panel.right).toInt()
            val insetBottom = (innerH - panel.bottom).toInt()
            // The rounded ends take room along the dock: keep the clock and the end buttons out of the curve
            val end = if (floating) (minOf(panel.width(), panel.height()) * 0.18f).toInt() else 0
            if (barForm) {
                val cross = (insetTop + insetBottom) / 2
                row.setPadding(base[0] + insetLeft + end, base[1] + cross, base[2] + insetRight + end, base[3] + cross)
                pillShift = (insetTop - insetBottom) / 2f
            } else {
                val cross = (insetLeft + insetRight) / 2
                row.setPadding(base[0] + cross, base[1] + insetTop + end, base[2] + cross, base[3] + insetBottom + end)
                pillShift = (insetLeft - insetRight) / 2f
            }
            applyShift(row)
        }
    }

    /** Offset of the pill's centre from the strip's, across the dock (px); 0 without the floating option. */
    private var pillShift = 0f
    private var shiftAnimator: android.animation.ValueAnimator? = null
    private var shiftK = 0f

    private fun shiftTarget(): Float =
        if (DockPrefs.floating(this) && !VirtualLauncher.appInFront && !VirtualLauncher.ownScreenInFront) 1f else 0f

    private fun applyShift(row: android.view.View) {
        shiftAnimator?.cancel()
        shiftK = shiftTarget()
        setShift(row, shiftK)
    }

    private fun setShift(
        row: android.view.View,
        k: Float,
    ) {
        if (barForm) row.translationY = pillShift * k else row.translationX = pillShift * k
    }

    /** Follows the compositor's morph (DockPanel.MORPH_MS, same curve): a translation, so nothing is laid out again. */
    private fun animateShift(
        row: android.view.View,
        target: Float,
    ) {
        if (target == shiftK && shiftAnimator == null) return
        shiftAnimator?.cancel()
        val from = shiftK
        shiftAnimator =
            android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = io.github.ezn24.droidcar.render.DockPanel.MORPH_MS
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener {
                    shiftK = from + (target - from) *
                        io.github.ezn24.droidcar.render.DockPanel
                            .progress(it.animatedFraction)
                    setShift(row, shiftK)
                }
                addListener(
                    object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            if (shiftAnimator === animation) shiftAnimator = null
                        }
                    },
                )
                start()
            }
    }

    /** The layout's padding of the content row before the floating inset was added. */
    private var contentPadding: IntArray? = null

    /** The car's safe-area band on this dock's sides (the edge it sits on is padded only for its content). */
    private fun safeInsets(): ControlInsets {
        val safe = VirtualLauncher.dockInsets
        val right = VirtualLauncher.dockOnRight
        return ControlInsets(
            if (barForm || !right) safe.left else 0,
            if (barForm) 0 else safe.top,
            if (barForm || right) safe.right else 0,
            safe.bottom,
        )
    }

    /** The row / column holding everything on the dock (the third child of the root, after wallpaper and scrim). */
    private fun contentRow(): android.view.ViewGroup? =
        (findViewById<View>(R.id.dockScrim)?.parent as? android.view.ViewGroup)?.let { root ->
            (0 until root.childCount).map { root.getChildAt(it) }.lastOrNull { it is LinearLayout } as? android.view.ViewGroup
        }

    /** Moves the clock / status group to the chosen end of the dock (layouts put it at the top / on the right). */
    private fun placeStatus() {
        val clock = clockView ?: return
        if (barForm) {
            // Bottom bar: the status column (signal + battery) and the clock each go to the left or right end of the row.
            // The layout groups them on the right; the group stays as the right-hand holder (status column, then clock).
            val group = barGroup ?: (clock.parent as? LinearLayout)?.also { barGroup = it } ?: return
            val row = barRow ?: (group.parent as? LinearLayout)?.also { barRow = it } ?: return
            val statusColumn = barStatusColumn ?: (statusView?.parent as? View)?.also { barStatusColumn = it } ?: return
            val clockLeft = DockPrefs.atStart(this, DockPrefs.DockItem.BAR_CLOCK)
            val statusLeft = DockPrefs.atStart(this, DockPrefs.DockItem.BAR_STATUS)
            listOf(clock, statusColumn).forEach { (it.parent as? android.view.ViewGroup)?.removeView(it) }
            // Left end, in front of Home: clock first, then the status column
            var left = 0
            if (clockLeft) row.addView(clock, left++)
            if (statusLeft) row.addView(statusColumn, left++)
            // Right end, in the group: status column, then clock
            if (!statusLeft) group.addView(statusColumn)
            if (!clockLeft) group.addView(clock)
            group.visibility = if (group.childCount == 0) View.GONE else View.VISIBLE
        } else {
            // Side strip: the clock and the status icons (signal, battery) each at the top or above the volume button
            val column = sideColumn ?: (clock.parent as? LinearLayout)?.also { sideColumn = it } ?: return
            val scroll = appsContainer?.parent as? View ?: return
            val status = listOfNotNull(statusView, batteryView)
            val clockTop = DockPrefs.atStart(this, DockPrefs.DockItem.SIDE_CLOCK)
            val statusTop = DockPrefs.atStart(this, DockPrefs.DockItem.SIDE_STATUS)
            (status + clock).forEach { column.removeView(it) }
            var top = 0
            if (clockTop) column.addView(clock, top++)
            if (statusTop) status.forEach { column.addView(it, top++) }
            var bottom = column.indexOfChild(scroll) + 1
            if (!clockTop) column.addView(clock, bottom++)
            if (!statusTop) status.forEach { column.addView(it, bottom++) }
        }
    }

    /** Containers of the clock / status views, remembered before they are moved around. */
    private var barGroup: LinearLayout? = null
    private var barRow: LinearLayout? = null
    private var barStatusColumn: View? = null
    private var sideColumn: LinearLayout? = null

    private fun applyDockPrefs() {
        applyStatusPrefs()
        val scrim = findViewById<View>(R.id.dockScrim) ?: return
        val alpha = (DockPrefs.scrimOpacity(this) * 255 / 100).coerceIn(0, 255)
        scrimAlpha = alpha
        scrim.post { retargetFloat(animate = false) }
        val wallpaper = wallpaperView ?: return
        val percent = DockPrefs.blur(this)
        // Glass (blur on): the dock no longer paints its own blurred wallpaper slice; the compositor blurs whatever lies under the
        // dock live (wallpaper and the map / cards sliding past) and the scrim above only tints it. Blur off: the old opaque dock.
        val glass = percent > 0
        val background = if (glass) android.graphics.Color.TRANSPARENT else android.graphics.Color.BLACK
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(background))
        findViewById<android.view.ViewGroup>(android.R.id.content)?.getChildAt(0)?.setBackgroundColor(background)
        wallpaper.visibility = if (glass) View.GONE else View.VISIBLE
        if (glass) {
            wallpaper.setRenderEffect(null)
            return
        }
        if (percent <= 0) {
            wallpaper.setRenderEffect(null)
        } else {
            val radius = percent / 100f * 40f * designScale
            wallpaper.setRenderEffect(
                android.graphics.RenderEffect.createBlurEffect(
                    radius,
                    radius,
                    android.graphics.Shader.TileMode.CLAMP,
                ),
            )
        }
    }

    /**
     * Re-decodes and swaps the image in the background when the wallpaper version changes (updated in sync with the desktop via the
     * listener).
     */
    private fun refreshWallpaperIfChanged() {
        val view = wallpaperView ?: return
        val current = WallpaperStore.version
        if (current == wallpaperShownVersion) return
        wallpaperShownVersion = current
        val params = view.layoutParams as? FrameLayout.LayoutParams ?: return
        Bg.run("wallpaper-dock") {
            val bitmap =
                runCatching {
                    WallpaperStore.aspectFillCanvas(
                        this@DockActivity,
                        params.width,
                        params.height,
                    )
                }.getOrNull()
            if (bitmap != null) {
                VirtualLauncher.logSink?.invoke(
                    "WALLPAPER-DOCK: bitmap=${bitmap.width}x${bitmap.height} " +
                        "view=${params.width}x${params.height} top=${params.topMargin}",
                )
                runOnUiThread { view.setImageBitmap(bitmap) }
            } else {
                VirtualLauncher.logSink?.invoke("WALLPAPER-DOCK: decode failed")
            }
        }
    }

    /** Shrinks the font step by step until the text fits the width (design px x designScale; trip 22 -> 12, per the design prototype). */
    private fun fitClockText(view: TextView) {
        // The driver's clock size (DockPrefs) scales both forms; this used to reset the size and ignore it (user report 2026-12-10)
        val scale = designScale * DockPrefs.clockSize(this) / 100f
        // Bottom bar: the clock sits beside the signal / battery column with room to spare, so it is drawn larger
        // (user report 2026-12-06: too small on a 1280x720 car); the side strip still fits it to the strip's width
        if (barForm) {
            view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, BAR_CLOCK_PX * scale)
            return
        }
        val available = view.width - view.paddingLeft - view.paddingRight
        if (available <= 0) return
        var size = 22f * scale
        view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size)
        val paint = view.paint
        // A larger clock than the strip holds still shrinks to fit it (only down to the 12 px floor)
        while (size > 12f * designScale && paint.measureText(view.text.toString()) > available) {
            size -= 0.5f * scale
            view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size)
        }
    }

    private fun updateBattery(intent: Intent?) {
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        if (level < 0 || scale <= 0) return
        val percent = level * 100 / scale
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging =
            status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
        runOnUiThread { batteryView?.setLevel(percent, charging) }
    }

    /**
     * Signal row next to the time: registers system callbacks (a failure only affects this row, not the dock). No Wi-Fi icon: a
     * session always runs over the car's Wi-Fi, so it said nothing (removed at the user's request 2026-12-07).
     */
    private fun startStatusTracking() {
        runCatching {
            val tm = getSystemService(android.telephony.TelephonyManager::class.java) ?: return@runCatching
            statusView?.setCellLevel(cellLevelOf(tm.signalStrength?.level ?: 0))
            tm.registerTelephonyCallback(mainExecutor, signalCallback)
        }
        runCatching {
            val request =
                android.net.NetworkRequest
                    .Builder()
                    .addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                    .build()
            getSystemService(android.net.ConnectivityManager::class.java)?.registerNetworkCallback(request, wifiCallback)
        }
    }

    /** Last Wi-Fi level (0..3, null = not on Wi-Fi) and whether the driver shows it (DockPrefs.showWifi). */
    private var wifiLevel: Int? = null
    private var wifiShown = true

    /**
     * Wi-Fi arcs: the RSSI of the Wi-Fi network (during a session, the head unit's hotspot). Removed 2026-12-07, back on
     * request 2026-12-10 with a switch. The callback runs on a background thread, so the view is updated on the main thread.
     */
    private val wifiCallback =
        object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(
                network: android.net.Network,
                caps: android.net.NetworkCapabilities,
            ) {
                val rssi = caps.signalStrength
                val wm = applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)
                val level =
                    if (rssi == android.net.NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED || wm == null) {
                        3
                    } else {
                        val max = wm.maxSignalLevel.coerceAtLeast(1)
                        ((wm.calculateSignalLevel(rssi) * 3f / max) + 0.5f).toInt().coerceIn(0, 3)
                    }
                runOnUiThread {
                    wifiLevel = level
                    if (wifiShown) statusView?.setWifiLevel(level)
                }
            }

            override fun onLost(network: android.net.Network) {
                runOnUiThread {
                    wifiLevel = null
                    statusView?.setWifiLevel(-1)
                }
            }
        }

    private var lastRendered: List<String>? = emptyList()

    /**
     * Icon table used in the last render (redraw after the desktop scan refreshes: the dock often finishes its first draw before the scan).
     */
    private var lastIconCache: Map<android.content.ComponentName, android.graphics.drawable.Drawable>? = null

    /**
     * Icon of a running app. The cache key is the launch component found by the desktop scan, while the map/media areas launch the
     * component
     * resolved via resolveActivity - when the launch entry is an activity-alias (e.g. Amap) the class names differ, and an exact lookup
     * misses and falls to the default robot icon. Fallbacks in order: cache entry with the same package -> system component icon -> app
     * icon.
     */
    private fun iconFor(
        component: android.content.ComponentName,
        cache: Map<android.content.ComponentName, android.graphics.drawable.Drawable>,
    ): android.graphics.drawable.Drawable =
        cache[component]
            ?: cache.entries.firstOrNull { it.key.packageName == component.packageName }?.value
            ?: runCatching { packageManager.getActivityIcon(component) }.getOrNull()
            ?: runCatching { packageManager.getApplicationIcon(component.packageName) }.getOrNull()
            ?: packageManager.defaultActivityIcon

    private fun refresh() {
        val container = appsContainer ?: return
        val apps = VirtualLauncher.dockApps()
        val current = apps.map { it.flattenToString() }
        val iconCache = VirtualLauncher.iconCache
        if (current == lastRendered && iconCache === lastIconCache) return
        lastRendered = current
        lastIconCache = iconCache
        container.removeAllViews()
        val density = resources.displayMetrics.density
        val iconPx = ((if (barForm) 32 else 30) * density).toInt()
        val pad = (6 * density).toInt()
        apps.forEach { component ->
            val drawable = iconFor(component, iconCache)
            // Render as a bitmap (same path as the desktop grid): setImageDrawable directly would let the ImageView
            // hold the shared Drawable instance for a long time, and once the grid rebind rewrites its bounds the rendering is misaligned
            // (real-device failure: after tapping home the dock icons shrank and shifted left)
            val bitmap = AppIcons.rounded(drawable, iconPx)
            container.addView(
                ImageView(this).apply {
                    setImageBitmap(bitmap)
                    setPadding(pad, pad, pad, pad)
                    contentDescription = component.shortClassName
                    tag = component.packageName
                    setOnClickListener {
                        if (VirtualLauncher.isDockMap(component)) {
                            Bg.run("dock-map") { VirtualLauncher.toggleMapFullscreen() }
                            return@setOnClickListener
                        }
                        Bg.run("launch-app") {
                            VirtualLauncher.launchApp(component)
                            VirtualLauncher.returnToDashboardOnExit = true
                        }
                    }
                },
                LinearLayout.LayoutParams(iconPx + pad * 2, iconPx + pad * 2),
            )
        }
        container.post {
            centerApps()
            recordIconRects()
        }
    }

    /**
     * Centres the app icons on the whole dock, not on the space between Home and the volume / status group, which is
     * off-centre (user report 2026-12-10). Shifted by translation, only as far as the free room in their own strip allows,
     * so they never run under the buttons beside them.
     */
    private fun centerApps() {
        val container = appsContainer ?: return
        val viewport = container.parent as? View ?: return
        val root = window?.decorView ?: return
        if (container.childCount == 0 || viewport.width <= 0) {
            container.translationX = 0f
            container.translationY = 0f
            return
        }
        val first = container.getChildAt(0)
        val last = container.getChildAt(container.childCount - 1)
        val at = IntArray(2)
        viewport.getLocationInWindow(at)
        if (barForm) {
            val contentW = last.right - first.left
            val room = ((viewport.width - contentW) / 2f).coerceAtLeast(0f)
            val viewportCenter = at[0] + viewport.width / 2f
            container.translationX = (root.width / 2f - viewportCenter).coerceIn(-room, room)
        } else {
            val contentH = last.bottom - first.top
            val room = ((viewport.height - contentH) / 2f).coerceAtLeast(0f)
            val viewportCenter = at[1] + viewport.height / 2f
            container.translationY = (root.height / 2f - viewportCenter).coerceIn(-room, room)
        }
    }

    private fun recordIconRects() {
        val container = appsContainer ?: return
        val pad = (6 * resources.displayMetrics.density)
        val rects = HashMap<String, android.graphics.RectF>()
        for (i in 0 until container.childCount) {
            val v = container.getChildAt(i)
            val pkg = v.tag as? String ?: continue
            VirtualLauncher.dockViewRect(v)?.let { r -> rects[pkg] = r.apply { inset(pad, pad) } }
        }
        iconOwner = this
        iconRects = rects
    }

    override fun onBackPressed() = Unit // The dock is resident and ignores Back
}
