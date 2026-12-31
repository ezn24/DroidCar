package io.github.ezn24.droidcar.launcher

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import io.github.ezn24.droidcar.launcher.settings.AppOrientationCompat
import io.github.ezn24.droidcar.launcher.settings.DisplayPrefs
import io.github.ezn24.droidcar.media.NotificationAccess
import io.github.ezn24.droidcar.render.CARD_MARGIN_PX
import io.github.ezn24.droidcar.render.DASH_GAP_PX
import io.github.ezn24.droidcar.render.DashLayout
import io.github.ezn24.droidcar.render.DashMetrics
import io.github.ezn24.droidcar.render.DualDisplayComposer
import io.github.ezn24.droidcar.render.OverlayCard
import io.github.ezn24.droidcar.shizuku.CarInputClient
import io.github.ezn24.droidcar.shizuku.Shell
import io.github.ezn24.droidcar.shizuku.ShizukuGate
import io.github.ezn24.droidcar.ui.ScreenDimmer
import io.github.ezn24.droidcar.util.Bg

/**
 * Virtual-display launcher (dual-display + GL compositing architecture):
 *
 *   dock display (narrow strip, DockActivity resident) --+
 *                                                        +-- DualDisplayComposer --> encoder Surface
 *   app display (GridActivity / third-party apps) -------+
 *
 * - Apps launch onto the app display (shell am start --display <app display>); launching the same component again brings back the existing
 * task (resume).
 * - Back to desktop = bring GridActivity to the foreground; background app tasks are not killed.
 * - TouchRouter splits touches by the x coordinate of the main picture: x < dockWidth -> dock display, otherwise -> app display
 * (translated).
 */
object VirtualLauncher {
    private const val HI_WIDEN_DELAY_MS = 500L
    private const val HI_NARROW_SETTLE_MS = 2_000L
    private const val TAG = "VirtualLauncher"

    /**
     * Common apps that register a media session but are not music players (chat / recorders); they do not enter the dashboard media area.
     */
    private val NON_MUSIC_PACKAGES =
        setOf(
            "org.telegram.messenger",
            "org.thunderdog.challegram",
            "com.whatsapp",
            "com.tencent.mm",
            "jp.naver.line.android",
            "com.facebook.orca",
            "com.sec.android.app.voicenote",
            "com.google.android.apps.recorder",
        )

    /** Closing background apps: at most how many rounds of "remove -> re-check", how long to wait per round, and the re-check interval. */
    private const val CLOSE_ROUNDS = 3
    private const val CLOSE_VERIFY_MS = 1_500L

    /** Re-check interval while closing car apps (each check is a full `dumpsys activity activities`; was 250 ms). */
    private const val CLOSE_POLL_MS = 400L

    /**
     * Dock width (dp; usable app-display width = total width - the pixels converted from this value). Includes clock / battery since the
     * CarPlay-style redesign.
     * Density baseline 420dpi (<-> Audi design canvas 1160x540), sent by SessionController proportionally to the canvas short side
     * - on high-resolution head units the dock strip and its text/icons scale up together, taking a constant 23.3% of the canvas short side
     * (= design 126/540; 2026-10-17 fix for "dock looks small at high resolution").
     */
    const val DOCK_WIDTH_DP = 48

    /**
     * Letterbox aspect ratio for portrait-locked apps (width/height, written to the system via Shizuku at session setup).
     * With the default (about 1.78) the window is only ~303px = 188dp@240dpi; 1.05 widens it to about 514px.
     */
    private const val LETTERBOX_ASPECT_RATIO = 1.05f

    /** Target logical width (dp) of the letterbox window: ~ phone screen width, triggering the compact phone layout of e-commerce apps. */
    private const val LETTERBOX_TARGET_DP = 410f

    /**
     * Supersampling ratio of the landscape app display (the only lever to shrink the fixed-pixel footprint, see the attach comment).
     * At 2.0 the pixel cost is 4x (visibly laggy per user testing); at 1.5 it is 2.25x and the fixed top area is
     * 12% (originally 18%) - a quality/smoothness compromise (tuned on user feedback 2026-10-11).
     */
    private const val APP_SUPERSAMPLE = 1.5f

    /** Upper bound of the supersampled app-display height (px; limits GPU/memory cost). */
    private const val SUPERSAMPLE_MAX_HEIGHT = 1620

    // ---- Fixed dashboard split (old geometry helper interface kept for compatible coordinate calls) ----
    // Ratio = tile main-axis length over the "usable length" (app-area main axis - end margins - handle width).

    /** Map/media ratio at the 1920x720 baseline (3:1); other resolutions adapt via [dashSplitFractionFor]. */
    const val DASH_SPLIT_DEFAULT_FRACTION = 3f / 4f

    /**
     * Target media-card "aspect ratio" (landscape = media card width / card height). Taken from the actual shape of 3:1 at 1920x720
     * (424/688 ~ 0.62) - the media card keeps this shape and the map takes the remaining width. On a portrait head unit the media card is
     * below,
     * and the target is "card height / card width".
     */
    const val MEDIA_CARD_ASPECT_LANDSCAPE = 0.62f
    const val MEDIA_CARD_ASPECT_PORTRAIT = 0.28f

    /**
     * Clamp of the adaptive ratio: map at least half, at most 80% (an ultra-wide screen must not shrink the media card into a thin strip).
     */
    const val ADAPTIVE_SPLIT_MIN = 0.55f
    const val ADAPTIVE_SPLIT_MAX = 0.8f

    /**
     * Computes the map/media split ratio from the app-area size (pure function, pinned by unit tests): the media card keeps a fixed shape,
     * the map takes the rest. 1920x720 -> ~0.75 (same as the old 3:1); 16:9 (e.g. 1280x720) -> ~0.61;
     * ultra-wide capped at 0.8; narrow screens not below 0.55.
     *
     * @param mainLen split main-axis length (landscape = app-area width, portrait = app-area height)
     * @param crossLen the other axis length (landscape = app-area height, portrait = app-area width)
     */
    fun dashSplitFractionFor(
        mainLen: Int,
        crossLen: Int,
        portrait: Boolean,
    ): Float {
        val usable = (mainLen - CARD_MARGIN_PX * 2 - DASH_GAP_PX).coerceAtLeast(1f)
        val cardCross = (crossLen - CARD_MARGIN_PX * 2).coerceAtLeast(1)
        val mediaLen = cardCross * if (portrait) MEDIA_CARD_ASPECT_PORTRAIT else MEDIA_CARD_ASPECT_LANDSCAPE
        return (1f - mediaLen / usable).coerceIn(ADAPTIVE_SPLIT_MIN, ADAPTIVE_SPLIT_MAX)
    }

    /**
     * Thickness factor of the bottom dock relative to the side bar (side bar width ~ 23% of canvas short side, bottom bar takes
     * 72% of it ~ 17%).
     */
    const val BOTTOM_DOCK_FACTOR = 0.72f

    /** Canvas of the last car (`settings` prefs), for the settings preview. */
    const val KEY_LAST_CANVAS_W = "last_canvas_w"
    const val KEY_LAST_CANVAS_H = "last_canvas_h"

    /** Split ratio in effect this session (used by the compositor's default midline formula). */
    fun currentDashSplitFraction(): Float = dashSplitFraction

    /** Ratio clamp domain: each card keeps at least 20%, so it cannot be dragged into a line (buttons / corners all squeezed out). */
    const val DASH_SPLIT_MIN_FRACTION = 0.2f

    const val DASH_SPLIT_MAX_FRACTION = 0.8f

    fun clampDashSplitFraction(fraction: Float): Float = fraction.coerceIn(DASH_SPLIT_MIN_FRACTION, DASH_SPLIT_MAX_FRACTION)

    /** Split geometry (app-area coordinates: landscape origin = dock right edge, portrait origin = stream top edge). */
    data class DashSplitGeom(
        val fraction: Float,
        /** Tile main-axis length (landscape = mapTileWidth, portrait = mapTileHeight). */
        val tileLen: Int,
        /** Handle-side edge of the tile (same semantics as the composer override). */
        val tileEdge: Float,
        /** Handle center. */
        val splitCenter: Float,
        /** Start of the content side of the opposite card (music card). */
        val otherStart: Float,
    )

    /**
     * Split geometry pure function (pinned by unit tests): usable length = main axis - margin x2 - handle width;
     * tileLen = ratio x usable; handle center = margin + tileLen + half handle (at 0.5 it sits exactly in the middle of
     * the app area, visually consistent with the old midline split); music card start = margin + tileLen + handle width.
     */
    fun dashSplitGeom(
        appMainLen: Int,
        fraction: Float,
    ): DashSplitGeom {
        val usable = (appMainLen - CARD_MARGIN_PX * 2 - DASH_GAP_PX.toInt()).coerceAtLeast(1)
        val clamped = clampDashSplitFraction(fraction)
        val tileLen = (clamped * usable).toInt()
        val edge = CARD_MARGIN_PX + tileLen
        return DashSplitGeom(
            fraction = clamped,
            tileLen = tileLen,
            tileEdge = edge.toFloat(),
            splitCenter = edge + DASH_GAP_PX / 2f,
            otherStart = edge + DASH_GAP_PX,
        )
    }

    val runningApps = LinkedHashSet<ComponentName>()

    fun sessionApps(): List<ComponentName> = synchronized(runningApps) { runningApps.toList().asReversed() }

    private fun recordSessionApp(
        component: ComponentName,
        displayId: Int,
    ) {
        synchronized(runningApps) {
            if (displayId <= 0 || displayId !in setOf(appDisplayId, appHiDisplayId, mapDisplayId, mediaDisplayId)) return
            runningApps.removeAll { it.packageName == component.packageName }
            runningApps.add(component)
        }
        notifyRunningAppsChanged()
    }

    private val runningAppsListeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    /**
     * Dock registration callback: refresh when the running list changes (the dock owns a display, is always resumed, and onResume no
     * longer fires).
     */
    fun addRunningAppsListener(listener: () -> Unit) {
        runningAppsListeners.add(listener)
    }

    fun removeRunningAppsListener(listener: () -> Unit) {
        runningAppsListeners.remove(listener)
    }

    private fun notifyRunningAppsChanged() {
        runningAppsListeners.forEach { runCatching { it() } }
    }

    /**
     * Desktop icon cache (used by DockActivity to show running-app icons). The desktop scan thread replaces the whole table while the
     * dock's
     * main thread reads concurrently - a volatile reference swap, so the old table a reader gets is still complete and self-consistent
     * (before, clear + per-entry
     * writes on one HashMap with no cross-display synchronization could corrupt it under concurrency).
     */
    @Volatile
    private var iconCacheRef: Map<ComponentName, Drawable> = emptyMap()

    val iconCache: Map<ComponentName, Drawable>
        get() = iconCacheRef

    /** Replaces the whole icon cache when the desktop scan completes. */
    fun replaceIconCache(fresh: Map<ComponentName, Drawable>) {
        iconCacheRef = fresh
        // The dock may finish its first draw before the desktop scan (only default icons could be drawn then): notify it to redraw after
        // the swap
        notifyRunningAppsChanged()
    }

    @Volatile
    var dockDisplayId: Int = -1
        private set

    @Volatile
    var appDisplayId: Int = -1
        private set

    /** Pixel width the dock occupies in the main composited picture (TouchRouter split threshold; landscape = width of the left strip). */
    @Volatile
    var dockOnRight: Boolean = false
        private set

    val appLeftPx: Int get() = if (dockAtBottom || dockOnRight) 0 else dockWidthPx
    val dockLeftPx: Int get() = if (dockOnRight) streamWidthPx - dockWidthPx else 0
    val appRightPx: Int get() = if (dockOnRight) dockLeftPx else streamWidthPx

    fun inDock(
        x: Int,
        y: Int,
    ): Boolean = dockHit(x, y, dockAtBottom, dockOnRight, appHeightPx, streamWidthPx, dockWidthPx)

    @Volatile
    var dockWidthPx: Int = 0
        private set

    /**
     * The dock is a bottom bar (portrait head unit, or landscape with the "Dock at bottom" layout); expresses dock position only, see
     * [splitVertical] for split direction.
     */
    @Volatile
    var dockAtBottom: Boolean = false
        private set

    /** Map on top, media below (portrait head unit / music-bar layout); false = side-by-side split. */
    @Volatile
    var splitVertical: Boolean = false
        private set

    /** Layout of this session (resolved at attach from preference and canvas, see [DashLayout.resolve]). */
    @Volatile
    var dashLayout: DashLayout = DashLayout.SIDE_BY_SIDE
        private set

    /** The head-unit canvas is portrait (basis for settings pages etc. to treat as "narrow screen", independent of dock position). */
    internal fun outputSize() = lastAttach?.let { it.width to it.height }

    fun isPortraitCanvas(): Boolean = streamHeightPx > streamWidthPx

    /** Dock bar height (portrait; TouchRouter splits by y). */
    @Volatile
    var dockHeightPx: Int = 0
        private set

    /** App-area height (portrait; y < appHeightPx belongs to the app display). */
    @Volatile
    var appHeightPx: Int = 0
        private set

    /**
     * Supersampling ratio of the app display (render ratio of the supersampled app display; 1 = no supersampled display created).
     * Touch coordinates are converted by the ratio of the current **active app display** (see [activeAppScale]).
     */
    @Volatile
    var hiScale: Float = 1f
        private set

    /** Supersampled app display (exists on landscape head units; -1 on portrait head units, where everything uses the native display). */
    @Volatile
    var appHiDisplayId: Int = -1
        private set

    /**
     * Display hosting the main-area desktop (GridActivity): landscape = supersampled display (keeps the existing look), portrait = native
     * display.
     */
    @Volatile
    var gridDisplayId: Int = -1
        private set

    /** Video-stream canvas size (baseline of the aspectFill mapping of desktop wallpaper slices). */
    @Volatile
    var streamWidthPx: Int = 0
        private set

    @Volatile
    var streamHeightPx: Int = 0
        private set

    // ---- Map display (dashboard split): a display dedicated to the map app; split = tile size, fullscreen = app-area size ----

    /** Map display displayId (created on landscape head units in trusted-display mode; -1 = none). */
    @Volatile
    var mapDisplayId: Int = -1
        private set

    @Volatile
    var mediaDisplayId: Int = -1
        private set

    /** Display of the last press injection (the assistive dot's "Back" in the dashboard goes to the last-operated map / music app). */
    @Volatile
    var lastTouchedDisplay: Int = -1

    @Volatile
    var mediaPaneOpen: Boolean = false
        private set

    private var mediaDisplay: VirtualDisplay? = null

    @Volatile
    var dashboardPanesSwapped = false
        private set

    @Volatile
    private var activeMapComponent: ComponentName? = null

    val activeMapPackage: String? get() = activeMapComponent?.packageName

    /** App currently in the media area (CarPlayMedia display); the dock does not duplicate it or the current map. */
    @Volatile
    private var activeMediaComponent: ComponentName? = null

    /**
     * Running apps shown by the dock: apps opened during the session, **minus the current map and the media-area app** -
     * they already have fixed places on the dashboard, and the dock is left for additionally opened apps (user request 2026-11-17).
     */
    fun dockApps(): List<ComponentName> {
        val hidden = setOfNotNull(activeMapComponent?.packageName, activeMediaComponent?.packageName)
        // The session's map leads the dock, like CarPlay's dock keeps the navigation app: one tap between the full-screen map and
        // the dashboard (user request 2026-12-06: before, the map went full screen only by tapping its dashboard card)
        return listOfNotNull(activeMapComponent) + synchronized(runningApps) { runningApps.filter { it.packageName !in hidden } }
    }

    /** Whether [component] is the dock's map entry (see [dockApps]). */
    fun isDockMap(component: ComponentName): Boolean = component.packageName == activeMapComponent?.packageName

    /** The dock's map entry: full-screen map <-> dashboard. Background thread, like the home key. */
    fun toggleMapFullscreen() {
        if (mapFullscreen) {
            setMapFullscreen(false)
            showDashboard()
            return
        }
        val map = activeMapComponent ?: return
        launchApp(map)
    }

    fun setDashboardPanesSwapped(
        context: Context,
        swapped: Boolean,
    ) {
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("dashboardPanesSwapped", swapped)
            .apply()
        dashboardPanesSwapped = swapped
        if (controls != ControlInsets()) requestRelayout("changed pane edges")
        notifyMapLayout()
    }

    fun mapPaneBounds(): io.github.ezn24.droidcar.render.PaneBounds =
        io.github.ezn24.droidcar.render.mapPaneBounds(
            appRightPx,
            appAreaHeight,
            appLeftPx,
            dashSplitPos,
            splitVertical,
            dashboardPanesSwapped,
        )

    /** Switches the foreground task on the same map display, keeping this selection; does not change the persisted default map. */
    @Synchronized
    fun switchMap(component: ComponentName): Boolean {
        val target = mapDisplayId
        if (target < 0) return false
        val previous = activeMapComponent?.packageName
        val ok = openMapTask(component, target)
        if (target != mapDisplayId) return false
        if (ok) {
            leftMaps.remove(component.packageName)
            if (previous != null && previous != component.packageName) closeLeftMapLater(previous)
            activeMapComponent = component
            recordSessionApp(component, target)
            // After fixMapBars had its turn the next opening logs the new state; unchanged lines are not repeated
            AppWindowLog.schedule(component.packageName, target) {
                mapDisplayId == target && activeMapComponent == component && (dashboardMode || mapFullscreen)
            }
            // Default map = last used map (user request 2026-11-15): if another map was opened on the desktop,
            // the split uses it on the next connection, with no need to change it in settings
            appContextRef?.let { DefaultMapPrefs.set(it, component.packageName) }
        }
        logSink?.invoke("MAP: ${component.packageName} -> map area display=$target ok=$ok")
        return ok
    }

    fun mediaPaneBounds(): io.github.ezn24.droidcar.render.PaneBounds =
        io.github.ezn24.droidcar.render.mediaPaneBounds(
            appRightPx,
            appAreaHeight,
            appLeftPx,
            dashSplitPos,
            splitVertical,
            dashboardPanesSwapped,
        )

    fun mediaAppBounds(): io.github.ezn24.droidcar.render.PaneBounds = mediaPaneBounds()

    @Volatile
    var dashboardPageAnimating = false
        private set

    @Volatile
    var dashboardUserDragging = false
        private set

    /** On swiping right from the first app page, the map follows the pager; the logical mode is committed once it settles. */
    fun beginDashboardPageDrag() {
        if (dashboardMode || mapFullscreen) return
        dashboardUserDragging = true
        dashboardPageAnimating = true
        setTileSlide(1f)
        composer?.setTileLayout(DualDisplayComposer.TileLayout.SPLIT)
        refreshOverlayCard()
    }

    /** Captures the composited head-unit picture (returns false when not connected); the callback runs on the GL thread. */
    fun requestCarFrame(callback: (android.graphics.Bitmap?) -> Unit): Boolean {
        val c = composer ?: return false
        c.requestCapture(callback)
        return true
    }

    /** fakeDrag interface of the desktop pager (registered by GridActivity; the callback switches to the main thread itself). */
    interface DashboardDragSink {
        fun begin(): Boolean

        fun dragBy(px: Float)

        fun end()
    }

    @Volatile
    var dashboardDragSink: DashboardDragSink? = null

    /**
     * Dashboard follow-finger left drag (called after TouchRouter claims the gesture): the GL map layer slides out with the finger driven
     * by the pager's onPageScrolled;
     * after release the pager settles and at IDLE the mode is committed by the landing point (same ending as dragging right from an app
     * page back to the dashboard).
     */
    fun beginDashboardDragOut(): Boolean {
        if (!dashboardMode || mapFullscreen) return false
        val sink = dashboardDragSink ?: return false
        dashboardUserDragging = true
        dashboardPageAnimating = true
        setTileSlide(0f)
        composer?.setTileLayout(DualDisplayComposer.TileLayout.SPLIT)
        if (!sink.begin()) {
            dashboardUserDragging = false
            dashboardPageAnimating = false
            return false
        }
        return true
    }

    /**
     * Knob: the dashboard -> desktop transition driven by a programmatic page change instead of a fake drag. The same state as a
     * finger drag-out (the GL map follows onPageScrolled, the IDLE callback commits the mode), without beginFakeDrag, which the
     * pager refuses while it still settles and which left the knob on the dashboard now and then (user report 2026-11-24).
     */
    fun beginDashboardSlideOut(): Boolean {
        if (!dashboardMode || mapFullscreen || dashboardPageAnimating) return false
        dashboardUserDragging = true
        dashboardPageAnimating = true
        setTileSlide(0f)
        composer?.setTileLayout(DualDisplayComposer.TileLayout.SPLIT)
        return true
    }

    /**
     * Head-unit map zoom key (ChairPlay "Controls" zoom in / out = event command changeMapZoomLevel): a two-finger pinch in the
     * middle of the map display, which every map app understands (Google Maps, Amap, Waze), on the dashboard card and in fullscreen.
     */
    fun zoomMap(zoomIn: Boolean) {
        val id = mapDisplayId
        val w = mapDisplayW
        val h = mapDisplayH
        if (id < 0 || w <= 0 || h <= 0) return
        // One gesture at a time: ChairPlay sends presses ~150 ms apart while a pinch takes ~0.5 s, and parallel pinches on the
        // same two slots scrambled each other. Presses beyond one waiting gesture are dropped.
        if (zoomPending.incrementAndGet() > 2) {
            zoomPending.decrementAndGet()
            return
        }
        zoomExecutor.execute {
            val svc = CarInputClient.service
            if (svc == null) {
                zoomPending.decrementAndGet()
                return@execute
            }
            val cx = w / 2
            val cy = h / 2
            val near = minOf(w, h) / 10
            val far = minOf(w, h) * 3 / 10
            val from = if (zoomIn) near else far
            val to = if (zoomIn) far else near
            runCatching {
                // Slots far above the head unit's contact ids, so a finger on the screen keeps its own stream
                // Paced like a real hand: Waze ignored the first, fast version (both fingers down in the same millisecond, 8 moves in
                // ~130 ms, lifted at once) while Google Maps zoomed. Second finger lands a little later, the spread takes ~320 ms,
                // and the fingers rest before lifting so the gesture ends as a pinch, not a fling.
                if (!svc.touchDown(ZOOM_SLOT_A, id, cx - from, cy)) {
                    logSink?.invoke("MAP: zoom gesture refused (another touch stream is active)")
                    return@runCatching
                }
                Thread.sleep(30)
                svc.touchDown(ZOOM_SLOT_B, id, cx + from, cy)
                Thread.sleep(30)
                for (step in 1..ZOOM_STEPS) {
                    val d = from + (to - from) * step / ZOOM_STEPS
                    svc.touchMove(ZOOM_SLOT_A, id, cx - d, cy)
                    svc.touchMove(ZOOM_SLOT_B, id, cx + d, cy)
                    Thread.sleep(16)
                }
                Thread.sleep(100)
                svc.touchUp(ZOOM_SLOT_B, id, cx + to, cy)
                Thread.sleep(20)
                svc.touchUp(ZOOM_SLOT_A, id, cx - to, cy)
            }.onFailure { logSink?.invoke("MAP: zoom gesture failed - ${it.message}") }
            zoomPending.decrementAndGet()
        }
    }

    private val zoomPending =
        java.util.concurrent.atomic
            .AtomicInteger()

    private val zoomExecutor =
        java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "map-zoom").apply { isDaemon = true }
        }

    private const val ZOOM_SLOT_A = 90
    private const val ZOOM_SLOT_B = 91
    private const val ZOOM_STEPS = 20

    fun dashboardDragBy(px: Float) {
        if (dashboardUserDragging) dashboardDragSink?.dragBy(px)
    }

    fun endDashboardDrag() {
        dashboardDragSink?.end()
    }

    fun finishDashboardPageSwitch(dashboard: Boolean) {
        if (!dashboardPageAnimating) return
        dashboardUserDragging = false
        dashboardPageAnimating = false
        setTileSlide(if (dashboardMode) 0f else 1f)
        composer?.setTileLayout(
            when {
                mapFullscreen -> DualDisplayComposer.TileLayout.FULLSCREEN
                dashboardMode -> DualDisplayComposer.TileLayout.SPLIT
                else -> DualDisplayComposer.TileLayout.HIDDEN
            },
        )
        refreshOverlayCard()
    }

    fun isMediaPaneVisible(): Boolean =
        mediaPaneOpen &&
            dashboardMode &&
            !mapFullscreen &&
            tileSlideFraction <= 0.01f &&
            composer?.hasMediaContent() == true

    fun closeMediaPane() {
        mediaPaneOpen = false
        composer?.showMediaPane = false
        notifyMapLayout()
    }

    /** Launch only on the separate media display; do not toggle the fullscreen-app state, do not move map or desktop tasks. */
    @Synchronized
    fun launchMediaApp(component: ComponentName): Boolean {
        val target = mediaDisplayId
        if (target < 0) {
            logSink?.invoke("MEDIA: media display unavailable, keeping the music card")
            return false
        }
        AppOrientationCompat.awaitPending()
        val onTarget = reuseVehicleTask(component.packageName, target)
        val result = startMapApp(component, target, forceNewTask = !onTarget, extraArgs = "--windowingMode 1")
        val ok = result.ok && result.output.contains("Starting:", ignoreCase = true)
        if (ok) {
            activeMediaComponent = component
            mediaPaneOpen = true
            composer?.showMediaPane = true
            notifyMapLayout()
            recordSessionApp(component, target)
            LetterboxHintController.clear()
        }
        logSink?.invoke("MEDIA: ${component.packageName} -> media area display=$target ok=$ok")
        return ok
    }

    /** Dashboard <-> desktop swipe progress (0 = tile in place, 1 = fully slid out): tile event injection is suppressed while swiping. */
    @Volatile
    var tileSlideFraction: Float = 0f
        private set

    /** The desktop stamps its slide fraction into its frames (SlideMarkerView); the compositor reads it back. */
    @Volatile
    var slideMarkerActive = false
        set(value) {
            field = value
            composer?.slideMarker = value
        }

    /** Driven by GridActivity with the pager swipe to move the tile visually. */
    fun setTileSlide(fraction: Float) {
        tileSlideFraction = fraction
        composer?.tileSlideFraction = fraction
    }

    /**
     * The "Display" setting switches the target frame rate live (silent when the compositor is not created - attach reads it from
     * preferences).
     */
    fun isLayoutTransitioning(): Boolean =
        suppressTouchDuringLayout(dashboardPageAnimating, dashboardUserDragging, composer?.isLayoutTransitioning() == true)

    val streamFps: Int? get() = composer?.targetFps

    fun setStreamFps(fps: Int) {
        val args = lastAttach ?: return
        composer?.targetFps = projectionFps(args.receiverFps, fps)
    }

    fun receiverFrameRateChanged(fps: Int) {
        val args = lastAttach ?: return
        args.receiverFps = fps
        setStreamFps(DisplayPrefs.fps(args.context))
    }

    internal data class DashboardSplit(
        val fraction: Float,
        val center: Float,
        val width: Int,
        val height: Int,
    )

    /** Publish matching tile dimensions and split position together for the renderer and touch routing. */
    @Volatile private var split = DashboardSplit(DASH_SPLIT_DEFAULT_FRACTION, -1f, 0, 0)
    val mapTileWidth: Int get() = split.width
    val mapTileHeight: Int get() = split.height
    val dashSplitPos: Float get() = split.center
    private val dashSplitFraction: Float get() = split.fraction

    internal fun dashboardSplit(
        width: Int,
        height: Int,
        left: Int,
        vertical: Boolean,
        percent: Int,
    ): DashboardSplit {
        val main = if (vertical) height else width
        val cross = if (vertical) width else height
        val fraction = DisplayPrefs.fixedMapFraction(percent) ?: dashSplitFractionFor(main, cross, vertical)
        val geometry = dashSplitGeom(main, fraction)
        val breadth = (cross - CARD_MARGIN_PX * 2).coerceAtLeast(1)
        return if (vertical) {
            DashboardSplit(fraction, geometry.splitCenter, breadth, geometry.tileLen)
        } else {
            DashboardSplit(fraction, geometry.splitCenter + left, geometry.tileLen, breadth)
        }
    }

    private fun splitFor(percent: Int): DashboardSplit {
        val raw = dashboardSplit(appAreaWidth, appAreaHeight, appLeftPx, splitVertical, percent)
        val c = appInsets()
        val main = if (splitVertical) appAreaHeight else appAreaWidth
        val start = if (splitVertical) c.top else c.left
        val end = if (splitVertical) c.bottom else slopedEdge?.rightAt(appAreaHeight / 3)?.coerceAtMost(c.right) ?: c.right
        if (start + end == 0) return raw
        val mapEdge = if (dashboardPanesSwapped) end else start
        val usable = (main - CARD_MARGIN_PX * 2 - DASH_GAP_PX.toInt()).coerceAtLeast(1)
        val length = (mapEdge + raw.fraction * (usable - start - end)).toInt().coerceIn(1, usable)
        val shift = length - if (splitVertical) raw.height else raw.width
        return if (splitVertical) {
            raw.copy(center = raw.center + shift, height = length)
        } else {
            raw.copy(center = raw.center + shift, width = length)
        }
    }

    /** App-area size (target size of the map display in fullscreen form). */
    @Volatile
    var appAreaWidth: Int = 0
        private set

    @Volatile
    var appAreaHeight: Int = 0
        private set

    @Volatile
    var mapFullscreen: Boolean = false
        private set

    /** Current logical size of the map display (idempotent baseline for resize; 0 = not created / released). */
    @Volatile
    private var mapDisplayW = 0

    @Volatile
    private var mapDisplayH = 0

    /**
     * Logical size of the native app display (source of truth for the display size in letterbox bar computation; constant after creation).
     */
    @Volatile
    private var appDisplayW = 0

    @Volatile
    private var appDisplayH = 0

    /** Logical size of the supersampled app display (same as above). */
    @Volatile
    private var appHiDisplayW = 0

    @Volatile
    private var appHiDisplayH = 0

    /**
     * Map display / media display density: based on 720 short side = 200dpi and scaled with the canvas (2026-11-17).
     * Previously fixed at 200dpi - an 800x480 map display was only ~534x271dp, the Google Maps search bar and bottom panel
     * filled the height and left only a sliver of map; after scaling it is ~800x408dp, the same proportions as 1920x720.
     * resize does not change density (logical size scales with pixels). Lower bound 120 so the ROM does not reject an abnormal density.
     */

    /** Width of the full-screen map in dp (app area at the map display's density); 0 before a session laid it out. */
    fun fullMapWidthDp(): Float = if (appAreaWidth <= 0) 0f else appAreaWidth * 160f / MAP_DISPLAY_DPI

    private val MAP_DISPLAY_DPI: Int get() = (200f * DashMetrics.scale).toInt().coerceIn(120, 600)

    /**
     * The media display renders at this multiple of its pane in pixels and density: normal apps keep their dp size (just
     * sharper), while apps that lay out with the phone's density regardless of the display (WeChat's call screen,
     * 2026-11-22: buttons blown up and cut off in a 427x688 pane; 2x on the 600 dpi S24 still gave it only ~228 dp, buttons
     * overlapping) get room in pixels. Chosen at attach so the pane is at least [MEDIA_MIN_PHONE_DP] wide in the phone's own
     * density (S24: 3x), 2..4. The compositor scales it back down.
     */
    @Volatile
    var mediaSupersample = 2
        private set

    private const val MEDIA_MIN_PHONE_DP = 320

    private fun mediaSupersampleFor(paneWidthPx: Int): Int {
        val phoneDensity =
            android.content.res.Resources
                .getSystem()
                .displayMetrics.density
        if (paneWidthPx <= 0) return 2
        return kotlin.math
            .ceil(MEDIA_MIN_PHONE_DP * phoneDensity / paneWidthPx)
            .toInt()
            .coerceIn(2, 4)
    }

    /** Whether dashboard (split) mode is active. */
    @Volatile
    var dashboardMode: Boolean = false
        private set(value) {
            field = value
            refreshDockSolid()
        }

    /** Dashboard mode change listener (GridActivity switches layout). */
    private val dashboardListeners = java.util.concurrent.CopyOnWriteArrayList<(Boolean) -> Unit>()

    fun addDashboardListener(listener: (Boolean) -> Unit) {
        dashboardListeners.add(listener)
    }

    fun removeDashboardListener(listener: (Boolean) -> Unit) {
        dashboardListeners.remove(listener)
    }

    private fun notifyDashboard() {
        refreshOverlayCard()
        dashboardListeners.forEach { runCatching { it(dashboardMode) } }
    }

    /** Map tile layout change listener (hidden / split / fullscreen). */

    /** The car's own home button from /info `oemIcons` (label + icon); null = the car offers none. */
    data class OemBlock(
        val label: String,
        val icon: android.graphics.Bitmap?,
    )

    @Volatile
    var oemBlock: OemBlock? = null
        private set

    private val oemListeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    fun addOemListener(listener: () -> Unit) {
        oemListeners.add(listener)
    }

    fun removeOemListener(listener: () -> Unit) {
        oemListeners.remove(listener)
    }

    /** Published when /info arrives (after the launcher's first frame) and cleared when the session ends. */
    fun setOemBlock(block: OemBlock?) {
        if (block == oemBlock) return
        oemBlock = block
        oemListeners.forEach { runCatching { it() } }
    }

    private val mapLayoutListeners = java.util.concurrent.CopyOnWriteArrayList<(Boolean) -> Unit>()

    fun addMapLayoutListener(listener: (Boolean) -> Unit) {
        mapLayoutListeners.add(listener)
    }

    fun removeMapLayoutListener(listener: (Boolean) -> Unit) {
        mapLayoutListeners.remove(listener)
    }

    private fun notifyMapLayout() {
        refreshOverlayCard()
        mapLayoutListeners.forEach { runCatching { it(mapFullscreen) } }
    }

    /** Built-in map priority order; other manually specified packages are also routed to the map display. */
    val MAP_PACKAGES_PRIORITY =
        listOf(
            "com.autonavi.amapauto",
            "com.baidu.naviauto",
            "com.autonavi.minimap",
            "com.baidu.BaiduMap",
            "com.tencent.map",
            "com.google.android.apps.maps",
            "com.google.android.apps.mapslite",
            "com.waze",
            // Morphe-patched builds (renamed packages) whose car service accepts DroidCar as host
            "org.ungoogled.android.apps.maps.microg",
            "com.waze.morphe",
            "com.here.app.maps",
            "net.osmand",
            "net.osmand.plus",
            "app.organicmaps",
            "com.mapswithme.maps.pro",
            "com.sygic.aura",
            "com.tomtom.gplay.navapp",
        )

    /**
     * "Music apps" that may enter the dashboard media area: they provide a system media-browse service (MediaBrowserService, standard for
     * car media apps)
     * and are not chat apps. Telegram voice and Samsung recorder recording/playback both register a "now playing" media session,
     * which once got them opened onto the media display by the music card, and then tapping them from the desktop also brought them back
     * to the media area (user feedback 2026-11-17).
     */
    fun isMusicApp(
        context: Context,
        packageName: String,
    ): Boolean {
        if (packageName in NON_MUSIC_PACKAGES) return false
        val pm = context.packageManager
        val category =
            runCatching { pm.getApplicationInfo(packageName, 0).category }
                .getOrDefault(android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED)
        if (category == android.content.pm.ApplicationInfo.CATEGORY_SOCIAL) return false
        val browser =
            android.content
                .Intent("android.media.browse.MediaBrowserService")
                .setPackage(packageName)
        return runCatching { pm.queryIntentServices(browser, 0).isNotEmpty() }.getOrDefault(false)
    }

    /** The music app that played last, see [DefaultMusicPrefs]. */
    fun rememberMusicApp(packageName: String?) {
        val context = appContextRef ?: return
        if (packageName == null) return
        Bg.run("last-music-app") {
            if (isMusicApp(context, packageName)) DefaultMusicPrefs.rememberPlayed(context, packageName)
        }
    }

    /** Installed map apps the user can size per car: the built-in list, the chosen default map and the session's map. */
    fun installedMapPackages(context: Context): List<String> {
        val pm = context.packageManager
        val candidates =
            MAP_PACKAGES_PRIORITY + listOfNotNull(DefaultMapPrefs.manualPackage(context), activeMapComponent?.packageName)
        return candidates.distinct().filter { pm.getLaunchIntentForPackage(it) != null }
    }

    fun isMapPackage(packageName: String): Boolean =
        packageName in MAP_PACKAGES_PRIORITY ||
            packageName == activeMapComponent?.packageName ||
            appContextRef?.let { DefaultMapPrefs.manualPackage(it) == packageName } == true

    /**
     * Installed default map (explicit user setting first - DefaultMapPrefs; otherwise the
     * first installed one in priority order; null = no map app at all).
     *
     * WARNING: this function is **only** a forward to [DefaultMapPrefs.resolve], and the latter must never call back
     * this function (infinite recursion -> StackOverflowError). The priority scan is implemented in place inside resolve,
     * which owns its correctness; this is kept only for the external API semantics (VirtualLauncher is the main
     * entry for callers). Settled 2026-10-18.
     */
    fun defaultMapComponent(context: Context): ComponentName? = DefaultMapPrefs.resolve(context)

    /**
     * Render ratio of the display hosting the desktop relative to the video stream (native display = 1, supersampled display = hiScale).
     * Used for size/offset conversion when the desktop draws its "full-stream canvas wallpaper slice".
     */

    /** The supersampled display spans the dock strip too (side dock, landscape); its x = 0 is the stream's x = 0. */
    @Volatile
    var hiFullWidth = false
        private set

    /**
     * Whether this session's supersampled display may span the dock strip at all (side dock, landscape). It does only while
     * DroidCar's own desktop is on it: another app laid out on the full width had its left edge hidden under the dock
     * (WeChat's chat list, 2026-11-28), so [setHiWide] narrows it to the app area before such an app opens and widens it
     * again when the desktop comes back.
     */
    @Volatile
    private var hiCanBeWide = false
    private var hiDensityDpi = 0
    private var hiAppWidth = 0

    private val hiResizeExecutor =
        java.util.concurrent.Executors
            .newSingleThreadExecutor()

    /** Set by GridActivity onResume / onPause. */
    @Volatile
    var desktopInFront = false
        set(value) {
            field = value
            refreshDockSolid()
        }

    /**
     * The dock is solid while a full-screen app or the full-screen map is up, glass only over the dashboard and the desktop
     * (user request 2026-12-06, as CarPlay's sidebar does): our own screens are the only ones the glass looks right over.
     */
    /**
     * The display the app area shows. The desktop resumes on its own display, so an app opened on the other app display
     * leaves it resumed: `desktopInFront` alone kept the dock glass over full-screen apps (Spotify on the F20 of issue #3,
     * 2026-12-10).
     */
    @Volatile
    private var appAreaDisplay = -1
        set(value) {
            field = value
            refreshDockSolid()
        }

    /**
     * Car settings or background apps (DroidCar's own screens on the desktop's display) are in front: the dock stays as
     * over the desktop. They counted as full-screen apps, so the dock turned solid (and a floating dock turned back into
     * the strip) on every visit (user report 2026-12-10).
     */
    @Volatile
    var ownScreenInFront = false
        set(value) {
            if (field == value) return
            field = value
            refreshDockSolid()
            // A floating dock turns back into the strip over our own screens too (user request 2026-12-10)
            composer?.dockOwnScreen = value
            appInFrontListeners.forEach { runCatching { it(appInFront) } }
        }

    private fun refreshDockSolid() {
        val desktopShown = (desktopInFront || ownScreenInFront) && (appAreaDisplay < 0 || appAreaDisplay == gridDisplayId)
        val solid = mapFullscreen || (!dashboardMode && !desktopShown)
        composer?.dockSolid = solid
        // An app or the full-screen map covers the app area: the dock offers the mini player there
        val inFront = solid
        if (inFront != appInFront) {
            appInFront = inFront
            appInFrontListeners.forEach { runCatching { it(inFront) } }
        }
    }

    /** The floating dock shows as a pill right now (not beside an app, car settings or background apps). */
    fun dockFloatingNow(): Boolean = appContextRef?.let { DockPrefs.floating(it) } == true && !appInFront && !ownScreenInFront

    /** A full-screen app or the full-screen map (not the desktop or dashboard) is in front. */
    @Volatile
    var appInFront = false
        private set

    private val appInFrontListeners = java.util.concurrent.CopyOnWriteArrayList<(Boolean) -> Unit>()

    fun addAppInFrontListener(listener: (Boolean) -> Unit) {
        appInFrontListeners.add(listener)
    }

    fun removeAppInFrontListener(listener: (Boolean) -> Unit) {
        appInFrontListeners.remove(listener)
    }

    /** Package of the app last opened in the app area (null before the first one). */
    fun frontAppPackage(): String? = if (mapFullscreen) activeMapComponent?.packageName else frontPackage

    @Volatile
    private var hiNarrowedAt = 0L

    /**
     * Desktop on the supersampled display came to the front: give it the full width again (background). Narrowing makes
     * the desktop recreate and resume once while the app is still opening, so wait a moment and only widen while the
     * desktop is really in front and not right after a narrow.
     */
    fun onDesktopResumed() {
        if (!hiCanBeWide || hiFullWidth) return
        hiResizeExecutor.execute {
            Thread.sleep(HI_WIDEN_DELAY_MS)
            if (desktopInFront && SystemClock.uptimeMillis() - hiNarrowedAt > HI_NARROW_SETTLE_MS) setHiWide(true)
        }
    }

    @Synchronized
    private fun setHiWide(wide: Boolean) {
        val id = appHiDisplayId
        if (!hiCanBeWide || id < 0 || wide == hiFullWidth) return
        val w = (((hiAppWidth + if (wide) dockWidthPx else 0) * hiScale).toInt() / 2) * 2
        val h = appHiDisplayH
        if (w <= 0 || h <= 0) return
        val applied =
            runCatching {
                if (displaysViaService) {
                    CarInputClient.service?.resizeDisplay(id, w, h, hiDensityDpi) == true
                } else {
                    val display = appHiDisplay ?: return@runCatching false
                    display.resize(w, h, hiDensityDpi)
                    true
                }
            }.getOrDefault(false)
        if (!applied) {
            logSink?.invoke("LAUNCHER: supersampled display resize to ${w}x$h failed")
            return
        }
        appHiDisplayW = w
        hiFullWidth = wide
        if (!wide) hiNarrowedAt = SystemClock.uptimeMillis()
        composer?.resizeHiInput(w, h, wide)
        logSink?.invoke("LAUNCHER: supersampled display ${if (wide) "full width (desktop)" else "app area (app)"} -> ${w}x$h")
    }

    /** Stream x of [displayId]'s left edge: 0 for the full-width supersampled display, the dock width for other app displays. */
    fun displayOriginX(displayId: Int): Int =
        when {
            dockAtBottom -> 0
            hiFullWidth && displayId >= 0 && displayId == appHiDisplayId -> 0
            else -> appLeftPx
        }

    /** Left padding (in the display's pixels) that keeps a CarDeck screen on the full-width display clear of the dock. */
    @Volatile internal var slopedEdge: EdgeShape? = null
        private set

    @Volatile internal var controls = ControlInsets()
        private set

    @Volatile internal var dockInsets = ControlInsets()
        private set

    internal fun appInsets() = controls.within(appLeftPx, 0, appAreaWidth, appAreaHeight, streamWidthPx, streamHeightPx)

    internal fun paneInsets(pane: io.github.ezn24.droidcar.render.PaneBounds) =
        controls.within(pane.left.toInt(), pane.top.toInt(), pane.width, pane.height, streamWidthPx, streamHeightPx)

    internal fun gridInsets(desktop: Boolean = false): ControlInsets {
        val full = appInsets()
        // Corners already have horizontal clearance in the grid. Do not also push all rows down.
        val straight =
            if (desktop) {
                controls.arcs?.edges?.within(
                    appLeftPx,
                    0,
                    appAreaWidth,
                    appAreaHeight,
                    streamWidthPx,
                    streamHeightPx,
                )
            } else {
                null
            }
        val c = if (straight != null) full.copy(top = straight.top, bottom = straight.bottom) else full
        val scale = gridScale()
        val dock = gridContentInsetPx()
        return ControlInsets(
            (c.left * scale).toInt() + if (dockOnRight) 0 else dock,
            (c.top * scale).toInt(),
            ((if (desktop) slopedEdge?.rightAt(streamHeightPx * 2 / 3)?.coerceAtMost(c.right) ?: c.right else c.right) * scale).toInt() +
                if (dockOnRight) dock else 0,
            (c.bottom * scale).toInt(),
        )
    }

    fun gridContentInsetPx(): Int =
        if (hiFullWidth &&
            gridDisplayId >= 0 &&
            gridDisplayId == appHiDisplayId
        ) {
            (dockWidthPx * hiScale).toInt()
        } else {
            0
        }

    // A rectangular host can only report one area. Prefer a sideways inset on wide
    // displays so the opposite map toolbar stays at the top. Narrow panes keep the
    // diagonal fit when the horizontal alternative would consume most of the map.
    internal fun mapControlInsets(): ControlInsets {
        val pane = if (mapFullscreen) null else mapPaneBounds()
        val fallback = if (pane == null) appInsets() else paneInsets(pane)
        val base = controls.arcs?.edges ?: return fallback
        val x = pane?.left?.toInt() ?: appLeftPx
        val y = pane?.top?.toInt() ?: 0
        val w = pane?.width ?: appAreaWidth
        val h = pane?.height ?: appAreaHeight
        val band = controls.band(maxOf(y, base.top), maxOf(streamHeightPx - y - h, base.bottom))
        val occupied = (band.left - x).coerceAtLeast(0) + (band.right - (streamWidthPx - x - w)).coerceAtLeast(0)
        if (occupied > w / 2) return fallback
        return band.within(x, y, w, h, streamWidthPx, streamHeightPx)
    }

    /**
     * Corner radii (top-left, top-right, bottom-left, bottom-right) for a card at [left]..[bottom] (stream pixels) that
     * follow the screen's own rounded corners: a card corner inside a screen corner's arc gets the arc's radius minus its
     * distance from the edge, so the card's edge runs parallel to the screen's (concentric corners, as Apple draws on
     * rounded displays). Elsewhere [base]. Before 2026-12-16 every card kept 24 px corners and a large screen corner
     * (ChairPlay test car: 79 % top right; the Cadillac CT5's shoulder) cut a hard notch out of the card instead.
     */
    internal fun concentricCorners(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        base: Float,
    ): FloatArray {
        val w = streamWidthPx.toFloat()
        val h = streamHeightPx.toFloat()
        val radii = screenCornerRadii()
        return FloatArray(4) { i ->
            val screenR = radii[i]
            val dx = if (i % 2 == 0) left else w - right
            val dy = if (i < 2) top else h - bottom
            if (screenR <= base || dx >= screenR || dy >= screenR) base else maxOf(base, screenR - maxOf(dx, dy))
        }
    }

    /** The screen's corner radii in stream pixels: the manual corner settings, else the CT5's shoulder (estimated). */
    private fun screenCornerRadii(): FloatArray {
        val arcs = controls.arcs?.delta
        val radii = FloatArray(4) { i -> arcs?.getOrNull(i)?.radius?.toFloat() ?: 0f }
        // The CT5 reports its outline only as a rectangle; its top-right shoulder reads as a large rounded corner. Its
        // size here is a guess from the sloped-edge model (inferred, not measured on the car).
        slopedEdge?.let { radii[1] = maxOf(radii[1], it.shoulder) }
        return radii
    }

    internal val curvedListEdge: Boolean get() =
        !dockOnRight &&
            (slopedEdge?.shapedRight == true || controls.arcs?.delta?.let { it[1].radius > 0 || it[3].radius > 0 } == true)

    /** Grid display pixels, including the dock only when it shares this display. */
    internal fun gridBand(
        above: Int = 0,
        below: Int = 0,
    ): ControlInsets {
        if (controls.arcs == null && slopedEdge == null) return gridInsets()
        val scale = gridScale().coerceAtLeast(0.01f)
        val base = controls.arcs?.edges ?: controls
        val band =
            controls.band(
                base.top + (above / scale).toInt(),
                maxOf(base.bottom, streamHeightPx - appAreaHeight) + (below / scale).toInt(),
                slopedEdge,
            )
        val left = (band.left - appLeftPx).coerceAtLeast(0)
        val right = (band.right - (streamWidthPx - appRightPx)).coerceAtLeast(0)
        if (left + right > appAreaWidth / 2) return gridInsets()
        val c = band.within(appLeftPx, 0, appAreaWidth, appAreaHeight, streamWidthPx, streamHeightPx)
        val dock = gridContentInsetPx()
        return ControlInsets(
            (c.left * scale).toInt() + if (dockOnRight) 0 else dock,
            (c.top * scale).toInt(),
            (c.right * scale).toInt() + if (dockOnRight) dock else 0,
            (c.bottom * scale).toInt(),
        )
    }

    fun gridScale(): Float = if (gridDisplayId >= 0 && gridDisplayId == appHiDisplayId) hiScale else 1f

    private var dockDisplay: VirtualDisplay? = null
    private var appDisplay: VirtualDisplay? = null
    private var appHiDisplay: VirtualDisplay? = null

    /** Handle of the map display in fallback form (trusted form creates it via shell, so there is no handle in this process). */
    private var mapDisplay: VirtualDisplay? = null

    @Volatile private var composer: DualDisplayComposer? = null

    fun requestDecoderRefresh() {
        composer?.requestDecoderRefresh()
    }

    /** ID of the current active app display (TouchRouter injection target). */
    fun activeAppDisplayId(): Int = if (composer?.isActiveAppHi() == true && appHiDisplayId >= 0) appHiDisplayId else appDisplayId

    /** Coordinate ratio of the current active app display (supersampled display = hiScale, native display = 1). */
    fun activeAppScale(): Float = if (composer?.isActiveAppHi() == true && appHiDisplayId >= 0) hiScale else ChatMode.scaleFor(appDisplayId)

    /** Rectangle of the app area in the output picture (origin at top) - used to position overlay cards. */
    fun appAreaRect(): RectF? {
        if (streamWidthPx <= 0 || streamHeightPx <= 0) return null
        return if (dockAtBottom) {
            RectF(0f, 0f, streamWidthPx.toFloat(), appHeightPx.toFloat())
        } else {
            RectF(appLeftPx.toFloat(), 0f, appRightPx.toFloat(), streamHeightPx.toFloat())
        }
    }

    /**
     * Where a notification banner may sit: the app area minus the car's side bands at the banner's height. It stays at
     * the top (owner's choice, 2026-12-16); centred on the whole app area it ran into the Cadillac CT5's curved right
     * shoulder (issue #4).
     */
    fun bannerArea(): RectF? {
        val area = appAreaRect() ?: return null
        val c =
            controls.band(0, (area.height() * 2 / 3).toInt(), slopedEdge).within(
                area.left.toInt(),
                0,
                area.width().toInt(),
                area.height().toInt(),
                streamWidthPx,
                streamHeightPx,
            )
        val inner = RectF(area.left + c.left, area.top, area.right - c.right, area.bottom)
        return if (inner.width() >= area.width() / 2) inner else area
    }

    /** Canvas UI density **scale** (dpi/160; same baseline as the dock display: 420dpi @ 540 short side). */
    fun uiDensity(): Float = ((420f * minOf(streamWidthPx, streamHeightPx) / 540f).coerceIn(120f, 1680f)) / 160f

    /**
     * Reads [rect] (map display pixels) of the map display's current frame from the compositor, see
     * [DualDisplayComposer.requestMapRegion]. False when there is no session / map display; the caller then falls
     * back to a system screenshot.
     */
    fun requestMapRegion(
        rect: android.graphics.Rect,
        callback: (android.graphics.Rect, IntArray?) -> Unit,
    ): Boolean {
        val c = composer ?: return false
        if (mapDisplayId < 0 || mapDisplayW <= 0 || mapDisplayH <= 0) return false
        // Clamped to the display: the callback gets the rectangle actually read
        val r = android.graphics.Rect(rect)
        if (!r.intersect(0, 0, mapDisplayW, mapDisplayH)) return false
        return c.requestMapRegion(r.left, r.top, r.width(), r.height(), mapDisplayW, mapDisplayH) { pixels -> callback(r, pixels) }
    }

    /** Logical pixel size of a given virtual display (fallback source of truth when letterbox probing lacks mMaxBounds). */
    fun hintDisplaySize(displayId: Int): Pair<Int, Int>? =
        when (displayId) {
            appDisplayId -> if (appDisplayW > 0) appDisplayW to appDisplayH else null
            appHiDisplayId -> if (appHiDisplayW > 0) appHiDisplayW to appHiDisplayH else null
            mapDisplayId -> if (mapDisplayW > 0) mapDisplayW to mapDisplayH else null
            mediaDisplayId -> mediaAppBounds().let { it.width * mediaSupersample to it.height * mediaSupersample }
            else -> null
        }

    /**
     * Frosted glass of the dock and notification banners (DualDisplayComposer layer model): the blur radius follows the dock blur
     * setting (same strength the dock's own blurred wallpaper had: percent x 40 design px), the glass is on whenever blur is, and the
     * compositor gets the wallpaper as backdrop layer 0 at a quarter of the stream size (it only ever samples it that small).
     */
    private fun applyGlass(context: Context) {
        val c = composer ?: return
        val percent = DockPrefs.blur(context)
        // Dock design px = stream px x (short side / 540) = DashMetrics.scale x 4/3
        c.glassSigmaPx = glassSigmaPx(percent)
        c.dockGlass = percent > 0
        c.dockFloating = DockPrefs.floating(context)
        c.onDockMorph = { target -> DockActivity.morphTo(target) }
        c.dockTintAlpha = (DockPrefs.scrimOpacity(context) * 255 / 100).coerceIn(0, 255)
        c.slideMarker = slideMarkerActive
        refreshDockSolid()
        val app = context.applicationContext
        val w = (streamWidthPx / 4).coerceAtLeast(1)
        val h = (streamHeightPx / 4).coerceAtLeast(1)
        Bg.run("glass-wallpaper") {
            val bitmap =
                runCatching {
                    io.github.ezn24.droidcar.ui.WallpaperStore
                        .aspectFillCanvas(app, w, h)
                }.getOrNull()
            if (composer === c) {
                c.backdropWallpaper = bitmap
                if (bitmap != null) marginSurface?.wallpaper(bitmap)
                c.dockSolidColor = bitmap?.let { dockToneOf(it) } ?: DualDisplayComposer.DEFAULT_DOCK_SOLID
            }
        }
    }

    /**
     * The solid dock's colour, picked from the wallpaper (user request 2026-12-06): the average of the quarter-size wallpaper the
     * glass already decodes, once per wallpaper change (no per-frame cost), kept dark and muted so the dock's white icons and
     * clock stay readable on it.
     */
    internal fun dockToneOf(bitmap: android.graphics.Bitmap): Int {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return DualDisplayComposer.DEFAULT_DOCK_SOLID
        var r = 0L
        var g = 0L
        var b = 0L
        var n = 0L
        val stepX = (w / 32).coerceAtLeast(1)
        val stepY = (h / 32).coerceAtLeast(1)
        for (y in 0 until h step stepY) {
            for (x in 0 until w step stepX) {
                val p = bitmap.getPixel(x, y)
                r += (p shr 16) and 0xFF
                g += (p shr 8) and 0xFF
                b += p and 0xFF
                n++
            }
        }
        if (n == 0L) return DualDisplayComposer.DEFAULT_DOCK_SOLID
        val hsv = FloatArray(3)
        android.graphics.Color.RGBToHSV((r / n).toInt(), (g / n).toInt(), (b / n).toInt(), hsv)
        hsv[1] = hsv[1].coerceAtMost(0.45f)
        hsv[2] = 0.17f
        return android.graphics.Color.HSVToColor(hsv)
    }

    /**
     * Gaussian sigma of all glass (dock, banners, music card) in stream pixels, from the dock blur setting: the sigma the dock's
     * old RenderEffect blur had (radius = percent x 40 design px, sigma = 0.57735 x radius + 0.5 as Skia converts it), so the
     * compositor's glass and the music card's RenderEffect blur look the same.
     */
    fun glassSigmaPx(percent: Int): Float {
        if (percent <= 0) return 0f
        val radius = percent / 100f * 40f * DashMetrics.scale * 4f / 3f
        return 0.57735f * radius + 0.5f
    }

    private val glassPrefsListener: () -> Unit = { appContextRef?.let { applyGlass(it) } }

    private val glassWallpaperListener: (Long) -> Unit = { _ -> appContextRef?.let { applyGlass(it) } }

    /** Attach / detach an overlay card on the compositor. */
    @Volatile
    private var hintOverlay: OverlayCard? = null

    @Volatile
    private var notificationOverlay: OverlayCard? = null

    fun setOverlayCard(card: OverlayCard?) {
        hintOverlay = card
        refreshOverlayCard()
    }

    /** Dock popups (mini player, volume; see DockPopup), each with its card while shown; above banners, below hints. */
    private val dockPopupOverlays = java.util.concurrent.ConcurrentHashMap<DockPopup, OverlayCard>()

    private val miniPlayerOverlay: OverlayCard?
        get() = DockPopup.current?.let { dockPopupOverlays[it] } ?: dockPopupOverlays.values.firstOrNull()

    fun setDockPopupOverlay(
        popup: DockPopup,
        card: OverlayCard?,
    ) {
        if (card == null) dockPopupOverlays.remove(popup) else dockPopupOverlays[popup] = card
        refreshOverlayCard()
    }

    fun setNotificationOverlay(card: OverlayCard?) {
        notificationOverlay = card
        refreshOverlayCard()
    }

    /** Knob focus frame (stream coordinates); null hides it. */
    fun setFocusRing(card: OverlayCard?) {
        composer?.focusRing = card
    }

    fun setAssistiveDot(card: OverlayCard?) {
        composer?.assistiveDot = card
    }

    fun isNotificationOverlayVisible(): Boolean = hintOverlay == null && miniPlayerOverlay == null && notificationOverlay != null

    fun refreshOverlayCard() {
        composer?.overlayCard =
            calibrationOverlay ?: hintOverlay ?: miniPlayerOverlay ?: notificationOverlay ?: MediaReturnControl.card()
        composer?.pageDots = pageDotsCard
    }

    /** Desktop page-dot snapshot (output-picture coordinates); see [DualDisplayComposer.pageDots]. */
    @Volatile
    private var pageDotsCard: OverlayCard? = null

    /**
     * Whether the page dots are instead drawn by the compositor above the map / media cards: when the dashboard split is visible
     * (including swiping to and from the app page)
     * and the map is not fullscreen. GridActivity hides its own page dots by the same criterion.
     */
    fun pageDotsOnTop(): Boolean = !mapFullscreen && (dashboardMode || (dashboardPageAnimating && tileSlideFraction < 0.999f))

    /** Whether the page dots should show (only while paging; driven by GridActivity from the pager swipe state). */
    @Volatile
    var pageDotsShowing: Boolean = false
        private set

    fun setPageDotsShowing(show: Boolean) {
        if (pageDotsShowing == show) return
        pageDotsShowing = show
        composer?.setPageDotsVisible(show)
    }

    /**
     * GridActivity reports the page-dot bitmap. [left]/[top] are pixel coordinates of the dots inside the **display hosting the desktop**;
     * that display may be the supersampled one (pixels = output x [gridScale]), so convert back to the output picture and then translate
     * to [appAreaRect].
     */
    fun setPageDots(
        bitmap: android.graphics.Bitmap?,
        left: Float,
        top: Float,
    ) {
        val area = appAreaRect()
        val scale = gridScale().coerceAtLeast(0.01f)
        pageDotsCard =
            if (bitmap == null || area == null) {
                null
            } else {
                val l = displayOriginX(gridDisplayId) + left / scale
                val t = area.top + top / scale
                OverlayCard(bitmap, l, t, l + bitmap.width / scale, t + bitmap.height / scale)
            }
        composer?.pageDots = pageDotsCard
    }

    /**
     * True when the voice-assistant overlay (Gemini) is open on the head-unit display hosting the desktop: the compositor pauses drawing
     * map/media cards,
     * and touches are no longer routed to the cards, so the native overlay is fully visible and tappable.
     */
    @Volatile
    var assistCoversDashboard = false
        private set

    /**
     * Display hosting the overlay (-1 = closed). Yielding the cards is needed only when it lands on the desktop display / the current
     * active app display -
     * overlays on other displays (map/media displays) are shown together with the cards anyway. Returns whether the cards were yielded.
     */
    fun setAssistOnCarDisplay(displayId: Int): Boolean {
        val cover = displayId >= 0 && (displayId == gridDisplayId || displayId == activeAppDisplayId())
        assistCoversDashboard = cover
        composer?.tilesSuppressed = cover
        refreshOverlayCard()
        return cover
    }

    fun isMediaReturnVisible(): Boolean =
        hintOverlay == null &&
            notificationOverlay == null &&
            !assistCoversDashboard &&
            dashboardMode &&
            mediaPaneOpen &&
            !mapFullscreen &&
            !dashboardPageAnimating

    /** Voice-assistant transparent display (-1 = not built); created on demand, see [ensureAssistDisplay]. */
    @Volatile
    var assistDisplayId: Int = -1
        private set

    @Volatile
    private var assistDensityDpi = 200

    /**
     * Builds the voice-assistant transparent display on demand (CarPlayAssist, app-area size, same density as the native app display,
     * trusted).
     * Background thread only (binder + shell). Returns -1 on failure and the caller falls back to the old approach.
     */
    @Synchronized
    fun ensureAssistDisplay(): Int {
        if (assistDisplayId >= 0) return assistDisplayId
        val svc = CarInputClient.service ?: return -1
        val surface = composer?.assistLayerSurface() ?: return -1
        if (appAreaWidth <= 0 || appAreaHeight <= 0) return -1
        val id =
            runCatching {
                svc.createDisplay("CarPlayAssist", appAreaWidth, appAreaHeight, assistDensityDpi, surface, true)
            }.getOrDefault(-1)
        if (id >= 0) {
            assistDisplayId = id
            applyIgnoreOrientationRequest(id)
        }
        logSink?.invoke(
            "ASSIST: transparent display " +
                if (id >= 0) "built id=$id ${appAreaWidth}x$appAreaHeight@${assistDensityDpi}dpi" else "creation failed",
        )
        return id
    }

    internal fun isProjectionDisplay(id: Int): Boolean =
        id > 0 && (id == appDisplayId || id == appHiDisplayId || id == dockDisplayId || id == mapDisplayId || id == mediaDisplayId)

    internal fun assistantCancelAt(
        x: Int,
        y: Int,
    ) = composer?.assistantCancel?.contains(x.toFloat(), y.toFloat()) == true

    internal fun showAssistantCancel(show: Boolean) {
        val target = composer ?: return
        if (show == (target.assistantCancel != null)) return
        target.assistantCancel =
            if (show && appAreaWidth > 0 && appAreaHeight > 0) {
                io.github.ezn24.droidcar.assist.AssistantCancel
                    .card(appLeftPx, appRightPx, appAreaHeight, dockOnRight)
            } else {
                null
            }
    }

    internal fun showAssistantNote(note: io.github.ezn24.droidcar.assist.AssistantNote) {
        composer?.assistantNote =
            if (appAreaWidth > 0 && appAreaHeight > 0) {
                io.github.ezn24.droidcar.assist.AssistantNoteCard
                    .card(note, appLeftPx, appRightPx, appAreaHeight, dockOnRight)
            } else {
                null
            }
    }

    internal fun holdAssistantBackground(moved: Boolean) {
        composer?.holdAssistantBackground(moved)
    }

    internal fun setAssistantPhase(phase: io.github.ezn24.droidcar.assist.AssistantPhase) {
        composer?.setAssistantPhase(phase)
    }

    /** Assistant layer visibility (overlay on / not on the assistant transparent display). */
    fun setAssistLayerVisible(visible: Boolean) {
        composer?.assistLayerVisible = visible
        refreshOverlayCard()
    }

    /** Session context (needed for re-probing after a letterbox restart; null when not attached). */
    fun appContext(): Context? = appContextRef

    /**
     * Attach: build the GL compositor -> in its ready callback build the two virtual displays -> launch Dock/Grid.
     * [encoderSurface] is the encoder input Surface; returns whether everything succeeded.
     */
    @SuppressLint("WrongConstant")
    @Volatile
    internal var manualArea: io.github.ezn24.droidcar.airplay.VisibleArea.Rect? = null
        private set
    private var marginSurface: io.github.ezn24.droidcar.render.InsetSurface? = null

    /**
     * One attach at a time. Overlapping AirPlay rounds once called this three times within 0.15 s (ChairPlay,
     * 2026-12-16): they overwrote each other's display sizes, one crashed creating a zero-width dock and another's
     * displays were never released. A dedicated lock, not the object monitor: the GL thread calls synchronized members.
     */
    private val attachLock = Any()

    fun attach(
        context: Context,
        encoderSurface: Surface,
        totalWidth: Int,
        totalHeight: Int,
        densityDpi: Int,
        receiverFps: Int,
        log: (String) -> Unit,
    ): Boolean =
        synchronized(attachLock) {
            attachNow(context, encoderSurface, totalWidth, totalHeight, densityDpi, receiverFps, log)
        }

    private fun attachNow(
        context: Context,
        encoderSurface: Surface,
        totalWidth: Int,
        totalHeight: Int,
        densityDpi: Int,
        receiverFps: Int,
        log: (String) -> Unit,
    ): Boolean {
        detach()
        stoppingComposer?.awaitStopped(3_000L)
        stoppingComposer = null
        lastAttach = AttachArgs(context.applicationContext, encoderSurface, totalWidth, totalHeight, densityDpi, receiverFps, log)

        val router = io.github.ezn24.droidcar.input.TouchRouter
        val safety = DisplayPrefs.safety(context)
        val inner = safety.canvas(totalWidth, totalHeight, router.reportedArea)
        slopedEdge =
            SlopedEdge.from(safety.mode, totalWidth, totalHeight, router.reportedArea, router.advisoryArea)
                ?: safety.sideSlope(totalWidth, totalHeight)
        controls = safety.controls(totalWidth, totalHeight, router.reportedArea, router.advisoryArea)
        log("DISPLAY: canvas=$inner controls=$controls")
        if (inner.width < totalWidth || inner.height < totalHeight) {
            log("DISPLAY: safety=$safety inner=$inner")
            val layer =
                io.github.ezn24.droidcar.render.InsetSurface(
                    encoderSurface,
                    totalWidth,
                    totalHeight,
                    inner.left,
                    inner.top,
                    inner.width,
                    inner.height,
                    log,
                )
            val input = layer.start()
            if (input != null) {
                marginSurface = layer
                manualArea = inner
                val density =
                    (densityDpi * minOf(inner.width, inner.height).toFloat() / minOf(totalWidth, totalHeight))
                        .toInt()
                        .coerceIn(120, 1680)
                return attachContent(context, input, inner.width, inner.height, density, receiverFps, log)
            }
            layer.release()
        }
        return attachContent(context, encoderSurface, totalWidth, totalHeight, densityDpi, receiverFps, log)
    }

    private fun attachContent(
        context: Context,
        encoderSurface: Surface,
        totalWidth: Int,
        totalHeight: Int,
        densityDpi: Int,
        receiverFps: Int,
        log: (String) -> Unit,
    ): Boolean {
        startMapWatch()
        // New session: user-level decisions such as "no more hints this session" are invalidated
        LetterboxHintController.resetSession()
        io.github.ezn24.droidcar.carapp.CarUiMaps
            .onSessionStart()
        // The "force app landscape" override **must be written before any app launch** (settled on a real Audi 3315
        // 2026-10-23): `am compat enable` kills the target app immediately (overrides only take effect in a new process) -
        // if written after the apps are launched, the map/desktop processes just spawned on the displays are killed on the spot and the
        // virtual displays
        // show only a static wallpaper, so the head unit receives a picture that never changes and never switches CarPlay UI (seen as
        // "streaming
        // but the head unit still shows its original UI"). The write is enqueued at pairing start (endpoint handling in SessionController),
        // and attach only drains it - usually already done (~0ms). Do not run applyAll synchronously here:
        // the screen-port keepAlive frames are sent only from the drainEncoder loop, and the drain thread starts only after this method
        // returns -
        // every 1s blocked here directly eats the ~10s tear-down budget of "RECORD -> first keepAlive"
        // (threshold measured on Audi).
        if (!AppOrientationCompat.awaitPending()) {
            log(
                "ORIENTATION: WARNING override writes did not drain within 6s - apps may launch with the old orientation config " +
                    "(first app launched after the write finishes gets killed once)",
            )
        }
        dashboardPanesSwapped =
            context
                .getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getBoolean("dashboardPanesSwapped", false)
        val density = densityDpi / 160f
        // Dock bar width scale ("Display" panel 50%-100%, takes effect next connection): thickness pixels are multiplied by the ratio
        // together with the dock display
        // density - the dp layout of the content is unchanged but rendered into fewer pixels, so the whole dock (icons / clock /
        // text) narrows proportionally; shrinking only thickness and not density would overflow or leave gaps. The 80px lower bound is
        // multiplied by the scale to prevent
        // it from being squeezed out on extreme canvases. Density lower bound 120 so the ROM does not reject an abnormal density.
        // Layout: dock position and split direction (narrow landscape can choose the music-bar / bottom-dock layout; portrait head units
        // are fixed)
        val layout = DashLayout.resolve(DisplayPrefs.dashboardLayout(context), totalWidth, totalHeight)
        dashLayout = layout
        splitVertical = layout.splitVertical
        // The bottom dock is thinner than the side bar (Android Auto style): thickness is multiplied with the dock display
        // density, so content shrinks proportionally without overflow
        val dockScale = DockPrefs.widthPercent(context) / 100f * if (layout.dockAtBottom) BOTTOM_DOCK_FACTOR else 1f
        val thicknessPx =
            (DOCK_WIDTH_DP * density * dockScale)
                .toInt()
                .coerceAtLeast((80 * dockScale).toInt().coerceAtLeast(1))
        val dockDensityDpi = (densityDpi * dockScale).toInt().coerceAtLeast(120)
        // Head-unit orientation decides dock position: landscape -> left vertical strip; portrait -> bottom bar (user request 2026-10-11)
        dockAtBottom = layout.dockAtBottom
        dockOnRight = !dockAtBottom && DockPrefs.rightHandDrive(context)
        // Layout scale must precede all geometry derivation (margins / gap / corner radius all follow it)
        DashMetrics.configure(totalWidth, totalHeight)
        streamWidthPx = totalWidth
        streamHeightPx = totalHeight
        // The phone settings' car preview draws this car's shape outside a session too
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_LAST_CANVAS_W, totalWidth)
            .putInt(KEY_LAST_CANVAS_H, totalHeight)
            .apply()
        val appWidth: Int
        dockInsets = controls.dock(dockAtBottom, dockOnRight)
        val side = if (dockOnRight) controls.right else controls.left
        val dockExtent = thicknessPx + if (dockAtBottom) controls.bottom else side
        if (dockAtBottom) {
            dockWidthPx = totalWidth
            dockHeightPx = dockExtent
            appHeightPx = (totalHeight - dockExtent).coerceAtLeast(200)
            appWidth = totalWidth
        } else {
            dockWidthPx = dockExtent
            dockHeightPx = totalHeight
            appHeightPx = totalHeight
            appWidth = (totalWidth - dockExtent).coerceAtLeast(200)
        }
        appAreaWidth = appWidth
        appAreaHeight = appHeightPx
        // Portrait app-display density: target logical window width ~ phone portrait width (LETTERBOX_TARGET_DP).
        // Wrongly using the dock's densityDpi (scaled with canvas resolution, not the phone density) squeezes the window to ~206dp - text
        // looks twice as large
        // (2026-10-14 portrait test: root cause of visibly oversized fonts in apps and desktop).
        val appPortraitDensity =
            (appWidth / LETTERBOX_TARGET_DP * 160f).toInt().coerceIn(160, 640)
        // Map display: created at the full app-area size, dynamically resized between split / fullscreen (see resizeMapDisplay).
        // Tile size = SPLIT draw rectangle; the margin uniformly uses the contract value CARD_MARGIN_PX (do not hard-code numbers again).
        // Prefer the car's fixed preset if set. Preview, displays and touch all use the same map fraction.
        // Tile main-axis length (landscape = width, portrait = height) = ratio x usable length.
        split = splitFor(DisplayPrefs.mapShare(context))
        log(
            "LAUNCHER: dashboard layout canvas=${totalWidth}x$totalHeight layout=$layout scale=${"%.2f".format(DashMetrics.scale)} " +
                "map ratio=${"%.2f".format(dashSplitFraction)}",
        )
        // Density choice for the landscape app display (calibrated by measurement 2026-10-11):
        // portrait-locked apps (e.g. Toutiao) are letterboxed into a narrow window on a landscape display; the window's logical width
        // = display height px / letterbox aspect ratio, then converted to dp by the display density. With high density the window is only
        // ~343dp
        // and the app shows the "big text, big search box" narrow-screen layout; at density ~200 the window is ~411dp ~ phone width,
        // and the app shows the compact phone layout (verified by screenshots). Goal: letterbox window ~ LETTERBOX_TARGET_DP.
        val landscapeApp = appWidth > appHeightPx
        // Supersampling: some apps (measured on Toutiao) reserve the top area by "phone status-bar physical pixels"
        // (28dp@560dpi = 98px raw pixels, independent of display density), taking 18% in a 540px-high stream
        // versus only 3.5% on the phone - it cannot be removed (drawn inside the app), only "render more pixels and scale back"
        // shrinks the share of fixed pixels. x2: 98px -> 49px (9%); supersampled height cap 1620px.
        val appScaleFactor =
            if (landscapeApp) {
                minOf(APP_SUPERSAMPLE, SUPERSAMPLE_MAX_HEIGHT.toFloat() / appHeightPx)
            } else {
                1f
            }
        // Side dock: the supersampled display (it hosts the desktop) also spans the strip under the dock, so the desktop, its
        // pages and the music card can slide under the glass dock and be seen blurred through it (user request 2026-11-26).
        // Its content keeps the app-area layout: the desktop pads its pages by the dock width (see gridContentInsetPx).
        hiFullWidth = landscapeApp && !dockAtBottom
        hiCanBeWide = hiFullWidth
        hiAppWidth = appWidth
        val appHiWidth = ((appWidth + if (hiFullWidth) dockWidthPx else 0) * appScaleFactor).toInt()
        val appHiHeight = (appHeightPx * appScaleFactor).toInt()
        this.hiScale = appScaleFactor
        val appHiDensity =
            if (landscapeApp) {
                val letterboxWindowPx = appHiHeight / LETTERBOX_ASPECT_RATIO
                (letterboxWindowPx / LETTERBOX_TARGET_DP * 160f).toInt().coerceIn(180, 640)
            } else {
                appPortraitDensity
            }
        hiDensityDpi = appHiDensity
        // Native app-display density: keep the **same logical size** as the supersampled display (app layout is unaffected by the display
        // it is on,
        // supersampling is only a render-resolution difference). Landscape: native 1034x540 @~200dpi = 827x432dp,
        // equal to the supersampled display's (1551x810 @301dpi) 824x431dp; portrait head unit: use the stream density directly.
        val appNativeDensity =
            if (landscapeApp) {
                val hiLogicalHeightDp = appHiHeight * 160f / appHiDensity
                (appHeightPx * 160f / hiLogicalHeightDp).toInt().coerceIn(160, 640)
            } else {
                appPortraitDensity
            }
        assistDensityDpi = appNativeDensity
        appAutoDensity = appNativeDensity

        // Wait for the Shizuku UserService to bind (a trusted virtual display needs shell privilege to create)
        var svc = CarInputClient.service
        if (svc == null &&
            ShizukuGate
                .state(context) ==
            ShizukuGate.State.READY
        ) {
            val deadline = SystemClock.uptimeMillis() + 2_500L
            while (svc == null && SystemClock.uptimeMillis() < deadline) {
                CarInputClient
                    .ensure(context)
                Thread.sleep(150)
                svc = CarInputClient.service
            }
        }
        val useTrusted = svc != null
        log("LAUNCHER: virtual-display mode=${if (useTrusted) "trusted (shell)" else "app-side (fallback)"}")

        val composer = DualDisplayComposer(encoderSurface, totalWidth, totalHeight, dockAtBottom, splitVertical)
        composer.hiFullWidth = hiFullWidth
        composer.flow =
            io.github.ezn24.droidcar.SessionController.videoSender
                ?.flow
        composer.targetFps = projectionFps(receiverFps, DisplayPrefs.fps(context))
        // The map / media displays follow this frame rate (they were fixed at 30 Hz and capped the map screen at 30 fps)
        runCatching { svc?.setSlowDisplayRefreshRate(composer.targetFps.toFloat()) }
        this.composer = composer
        // Thermal status (0 none .. 6 shutdown) and battery temperature on the 30 s fps line, to tell which load heats
        // the phone (user report 2026-12-07)
        val power = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        val batteryCtx = context.applicationContext
        val pace =
            io.github.ezn24.droidcar.video
                .StreamPace { line -> log(line) }
        io.github.ezn24.droidcar.video.StreamPace.current = pace
        composer.streamPace = pace
        pace.thermal(power?.currentThermalStatus ?: 0)
        composer.statsLog = { line ->
            val thermal = power?.currentThermalStatus ?: -1
            pace.thermal(thermal)
            val tenths =
                runCatching {
                    batteryCtx
                        .registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
                        ?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                }.getOrNull()
            val battery = if (tenths == null || tenths == Int.MIN_VALUE) "?" else "%.1f".format(java.util.Locale.ROOT, tenths / 10f)
            log("$line thermal=$thermal battery=${battery}C")
        }
        applyGlass(context)
        DockPrefs.addListener(glassPrefsListener)
        io.github.ezn24.droidcar.ui.WallpaperStore
            .addListener(glassWallpaperListener)
        val displaysCreated = arrayOf(false)
        composer.onSurfacesReady = { dockSurface, appSurface, appHiSurface, mapSurface, mediaSurface ->
            // Preferred: create a trusted virtual display via Shizuku shell (VIRTUAL_DISPLAY_FLAG_TRUSTED) -
            // lets new tasks of third-party apps land on that display; fixes "tasks from in-app jumps get redirected to the phone main
            // screen".
            var viaService = false
            if (useTrusted) {
                runCatching {
                    // Leftover cleanup: same-name virtual displays left by a process restart / the previous session keep occupying their
                    // slots if not released
                    // (new width / new surface does not take effect - root cause of "no visual change after widening the dock" 2026-10-11)
                    val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
                    val preserved = preservedDisplayIds()
                    val released = HashSet<Int>()
                    dm.displays
                        .filter { it.displayId !in preserved }
                        .filter {
                            it.name == "CarPlayDock" ||
                                it.name == "CarPlayApp" ||
                                it.name == "CarPlayAppHi" ||
                                it.name == "CarPlayMap" ||
                                it.name == "CarPlayMedia" ||
                                it.name == "CarPlayAssist"
                        }.forEach { stale ->
                            runCatching { svc!!.releaseDisplay(stale.displayId) }
                                .onSuccess {
                                    released += stale.displayId
                                    log("LAUNCHER: released leftover virtual display ${stale.name}#${stale.displayId}")
                                }
                        }
                    // The dock is private, so the list above never shows it: a dock left by an overlapping attach
                    // stayed on for the whole process (CarPlayDock#721 next to #729, 2026-12-16). Ask the service
                    // for what it holds; an older service without the call answers with an exception.
                    runCatching { svc!!.heldDisplays() }.getOrNull()?.filter { it !in preserved && it !in released }?.forEach { id ->
                        runCatching { svc!!.releaseDisplay(id) }
                            .onSuccess { if (it) log("LAUNCHER: released leftover held virtual display #$id") }
                    }
                    Thread.sleep(150) // Wait for the system to finish unregistering
                    // Lock-screen streaming: displays go on a virtual device associated with this car (empty = legacy)
                    runCatching {
                        svc!!.setCompanionDevice(
                            io.github.ezn24.droidcar.bt.BtSessionGate.lastPeerAddress
                                .orEmpty(),
                        )
                    }
                    // The dock display is not declared trusted: it hosts only our own DockActivity, preventing third-party tasks from
                    // escaping onto it
                    val dockId =
                        svc!!.createDisplay(
                            "CarPlayDock",
                            dockWidthPx,
                            dockHeightPx,
                            dockDensityDpi,
                            dockSurface,
                            false,
                        )
                    val appId =
                        svc!!.createDisplay(
                            "CarPlayApp",
                            appWidth,
                            appHeightPx,
                            appNativeDensity,
                            appSurface,
                            true,
                        )
                    // Supersampled display (absent on portrait head units, and also absent in app-side fallback)
                    val appHiId =
                        if (appHiSurface != null) {
                            svc!!.createDisplay(
                                "CarPlayAppHi",
                                appHiWidth,
                                appHiHeight,
                                appHiDensity,
                                appHiSurface,
                                true,
                            )
                        } else {
                            -1
                        }
                    // Map display (created for both orientations; created at full app-area size, dynamically resized between split /
                    // fullscreen)
                    val mapId =
                        if (mapSurface != null) {
                            svc!!.createDisplay(
                                "CarPlayMap",
                                appWidth,
                                appHeightPx,
                                MAP_DISPLAY_DPI,
                                mapSurface,
                                true,
                            )
                        } else {
                            -1
                        }
                    if (dockId >= 0 && appId >= 0) {
                        dockDisplayId = dockId
                        appDisplayId = appId
                        appDisplayW = appWidth
                        appDisplayH = appHeightPx
                        if (appHiId >= 0) {
                            appHiDisplayId = appHiId
                            appHiDisplayW = appHiWidth
                            appHiDisplayH = appHiHeight
                        } else if (appHiSurface != null) {
                            log("LAUNCHER: supersampled display creation failed - this session uses native displays throughout")
                        }
                        if (mapId >= 0) {
                            mapDisplayId = mapId
                            // Creation size = full app-area size (idempotent baseline of resizeMapDisplay)
                            mapDisplayW = appWidth
                            mapDisplayH = appHeightPx
                        } else if (mapSurface != null) {
                            log("LAUNCHER: map display creation failed - dashboard has no map tile")
                        }
                        viaService = true
                    } else {
                        // Leave a trace per display: ROMs such as EMUI **silently return null**
                        // (no exception) from shell-side createVirtualDisplay - without this line a whole-session fallback would log only
                        // the word
                        // "fallback", and there would be no way to tell which display was rejected (located on a Huawei Mate30Pro / EMUI12
                        // 2026-10-20)
                        if (dockId < 0) {
                            log(
                                "LAUNCHER: trusted display CarPlayDock creation failed " +
                                    "(createVirtualDisplay returned null - ROM limits shell-side displays?)",
                            )
                        }
                        if (appId < 0) {
                            log("LAUNCHER: trusted display CarPlayApp creation failed (same as above)")
                        }
                        // Partial success: release the ones already built
                        if (dockId >= 0) runCatching { svc!!.releaseDisplay(dockId) }
                        if (appId >= 0) runCatching { svc!!.releaseDisplay(appId) }
                        if (appHiId >= 0) runCatching { svc!!.releaseDisplay(appHiId) }
                        if (mapId >= 0) runCatching { svc!!.releaseDisplay(mapId) }
                        runCatching { svc!!.closeVirtualDevice() }
                    }
                }.onFailure { log("LAUNCHER: trusted display creation error ${it.message}") }
            }
            if (viaService) {
                displaysViaService = true
                log(
                    "LAUNCHER: three displays created (trusted) dock=$dockDisplayId(${dockWidthPx}px) " +
                        "app=$appDisplayId(${appWidth}x$appHeightPx @${appNativeDensity}dpi) " +
                        "appHi=$appHiDisplayId(${appHiWidth}x$appHiHeight @${appHiDensity}dpi scale=x$appScaleFactor)",
                )
                // Session established: write the compat override for the "force app landscape" list - **moved to the start of attach**
                // (write the override first, then launch apps; see the comment at the start of attach; not enqueued again here).
                // Music-card data source first: session setup is a reliable moment where "Shizuku is certainly available",
                // so top up notification access once more (idempotent; returns directly if already granted).
                // Covers the whole path "Shizuku was not ready at app start and became ready later".
                Bg.run("notification-access-session") {
                    NotificationAccess.ensureGranted(context.applicationContext, log)
                }
                // Delete again 8 seconds later: session start is busy creating displays / launching the map / producing the first frame,
                // and dumpsys competes with it for CPU and binder
                Bg.run("stale-car-tasks") {
                    Thread.sleep(8_000)
                    if (appContextRef != null) purgeRememberedTasks(context.applicationContext)
                }
                // The override write is asynchronous (probe internally does awaitPending to wait for it to drain);
                // if the app is already running and was earlier restored as a portrait window, it can be detected here and the hint given.
                LetterboxHintController.scheduleProbe(context, "session established")
            } else {
                // Fallback: app-side PUBLIC displays (tasks from in-app jumps escape to the phone main screen; a degraded form that stays
                // as usable as possible)
                val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
                dockDisplay =
                    dm.createVirtualDisplay(
                        "CarPlayDock",
                        dockWidthPx,
                        dockHeightPx,
                        dockDensityDpi,
                        dockSurface,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
                        null,
                        null,
                    )
                appDisplay =
                    dm.createVirtualDisplay(
                        "CarPlayApp",
                        appWidth,
                        appHeightPx,
                        appNativeDensity,
                        appSurface,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
                        null,
                        null,
                    )
                if (appHiSurface != null) {
                    appHiDisplay =
                        dm.createVirtualDisplay(
                            "CarPlayAppHi",
                            appHiWidth,
                            appHiHeight,
                            appHiDensity,
                            appHiSurface,
                            DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
                            null,
                            null,
                        )
                    appHiDisplayId = appHiDisplay?.display?.displayId ?: -1
                    appHiDisplayW = appHiWidth
                    appHiDisplayH = appHiHeight
                }
                // The map display is built too (app-side PUBLIC): the map launches via shell `am start --display`,
                // which needs no trust; resize uses the app-side public API (see resizeMapDisplay).
                // The fallback form once never built a map display - after trusted creation failed silently on EMUI12,
                // the dashboard never had a map tile (measured on a Huawei Mate30Pro 2026-10-20).
                if (mapSurface != null) {
                    mapDisplay =
                        dm.createVirtualDisplay(
                            "CarPlayMap",
                            appWidth,
                            appHeightPx,
                            MAP_DISPLAY_DPI,
                            mapSurface,
                            DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
                            null,
                            null,
                        )
                    val fallbackMapId = mapDisplay?.display?.displayId ?: -1
                    if (fallbackMapId >= 0) {
                        mapDisplayId = fallbackMapId
                        mapDisplayW = appWidth
                        mapDisplayH = appHeightPx
                    } else {
                        log("LAUNCHER: map display (fallback) creation failed - dashboard has no map tile")
                    }
                }
                dockDisplayId = dockDisplay?.display?.displayId ?: -1
                appDisplayId = appDisplay?.display?.displayId ?: -1
                appDisplayW = appWidth
                appDisplayH = appHeightPx
                log(
                    "LAUNCHER: three displays created (fallback) dock=$dockDisplayId(${dockWidthPx}px) " +
                        "app=$appDisplayId(${appWidth}x$appHeightPx @${appNativeDensity}dpi) " +
                        "appHi=$appHiDisplayId(${appHiWidth}x$appHiHeight @${appHiDensity}dpi scale=x$appScaleFactor) " +
                        "map=$mapDisplayId(${mapDisplayW}x$mapDisplayH) - trusted displays unavailable, fell back to PUBLIC",
                )
                // Fallback displays follow the phone's lock screen and may refuse touch (Pixel 9 Pro XL, issue #9, where the
                // same phone had trusted ones the day before): say why the service refused
                CarInputClient.service?.let { service ->
                    runCatching { service.recentLog() }.getOrNull()?.lines()?.forEach { log("SERVICE: $it") }
                } ?: log("SERVICE: not connected")
            }
            // Media display is optional: on failure keep the control card, and do not let the main session fail along with it
            val mediaBounds = mediaAppBounds()
            runCatching {
                if (viaService) {
                    mediaDisplayId =
                        svc!!.createDisplay(
                            "CarPlayMedia",
                            mediaBounds.width * mediaSupersample,
                            mediaBounds.height * mediaSupersample,
                            MAP_DISPLAY_DPI * mediaSupersample,
                            mediaSurface,
                            true,
                        )
                } else {
                    val manager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
                    mediaDisplay =
                        manager.createVirtualDisplay(
                            "CarPlayMedia",
                            mediaBounds.width * mediaSupersample,
                            mediaBounds.height * mediaSupersample,
                            MAP_DISPLAY_DPI * mediaSupersample,
                            mediaSurface,
                            DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
                        )
                    mediaDisplayId = mediaDisplay?.display?.displayId ?: -1
                }
            }.onFailure { log("MEDIA: media display creation failed: ${it.message}") }
            displaysCreated[0] = dockDisplayId >= 0 && appDisplayId >= 0
        }
        // Decided before composer.start: its media input buffer and the CarPlayMedia display (created in onSurfacesReady)
        // must use the same factor, or the display draws into a smaller buffer and only its top-left part shows
        mediaSupersample = mediaSupersampleFor(mediaAppBounds().width)
        log("MEDIA: media display supersampled x$mediaSupersample (${mediaAppBounds().width}x${mediaAppBounds().height} pane)")
        return try {
            composer.start(
                dockWidthPx,
                dockHeightPx,
                appWidth,
                appHeightPx,
                if (landscapeApp) appHiWidth else 0,
                if (landscapeApp) appHiHeight else 0,
                appWidth,
                appHeightPx,
                mediaAppBounds().width * mediaSupersample,
                mediaAppBounds().height * mediaSupersample,
            )
            if (!displaysCreated[0]) {
                log("LAUNCHER: virtual display creation failed")
                detach()
                return false
            }
            // App-display orientation policy: **ignore the orientation requested by apps**, keeping the virtual display in the form it was
            // created.
            // Portrait apps (Toutiao etc.) on a landscape head unit request portrait; if the system complies it rotates the whole
            // virtual display (rotation 0->3 in dumpsys, logical size 2251x1152->1152x2251),
            // while the compositor maps the whole picture and touches are converted with unrotated coordinates - seen as "resolution
            // changed +
            // clicks drift and miss targets", and returning to the desktop is still in the rotated state (measured 2026-10-18).
            // Staying shrunk inside the letterbox (see aspectRatio below) is the proper form for a head unit.
            applyIgnoreOrientationRequest(appDisplayId, appHiDisplayId, mapDisplayId, mediaDisplayId)
            applyAppDensity(appDisplayId)
            if (appHiDisplayId != appDisplayId) applyAppDensity(appHiDisplayId)
            // Widen the letterbox window of portrait apps (default narrow strip -> phone width); restored on disconnect (detach)
            Shell.exec("cmd window set-letterbox-style --aspectRatio $LETTERBOX_ASPECT_RATIO")
            log(
                "LAUNCHER: letterbox aspect ratio=$LETTERBOX_ASPECT_RATIO " +
                    "appDensity=${appNativeDensity}dpi appHiDensity=${appHiDensity}dpi",
            )
            // Self-launched components must be written as "applicationId/absolute class name": `am -n` only accepts the form with a slash,
            // and a relative class name is expanded against applicationId - under the .rd debug package (applicationId suffix)
            // `pkg/.launcher.DockActivity` points to a nonexistent class and a bare class name is rejected outright
            // (Bad component name); both spellings make dock/grid launch fail and the head unit black
            // at 0fps (measured with the .rd package 2026-10-21). The absolute class name comes from the Class reference and follows
            // refactors automatically.
            val selfPkg = context.packageName
            // The first picture settles directly into the split; it must not depend on the user pressing Home to launch the map.
            appContextRef = context.applicationContext
            dashboardMode = true
            setTileSlide(0f)
            composer.setTileLayout(DualDisplayComposer.TileLayout.SPLIT)
            val dockOk = startOn(dockDisplayId, "$selfPkg/${DockActivity::class.java.name}")
            gridDisplayId = if (appHiDisplayId >= 0) appHiDisplayId else appDisplayId
            val gridOk = startOn(gridDisplayId, "$selfPkg/${GridActivity::class.java.name}")
            log("LAUNCHER: dock=$dockOk grid=$gridOk gridDisplay=$gridDisplayId")
            if (dockOk && gridOk) prepareDashboardMap()
            // When the desktop is on the supersampled display, the default active display = the supersampled display (the desktop shows at
            // launch)
            if (appHiDisplayId >= 0) composer.requestActiveApp(true)
            appAreaDisplay = gridDisplayId
            startShizukuHealer()
            // Dimming curtain component ready (keep-awake + curtain feature; the main screen switch controls start/stop)
            ScreenDimmer
                .attach(context)
            io.github.ezn24.droidcar.assist.AssistOverlayController
                .start(context, log)
            AssistiveDot.attach(context)
            dockOk && gridOk
        } catch (error: IllegalStateException) {
            log("LAUNCHER: GL compositor failed to start - ${error.message}")
            detach()
            false
        }
    }

    /** Trusted-display flag: when true the virtual displays are held by the shell UserService and must be released through the service. */
    @Volatile
    private var displaysViaService = false

    @Volatile
    private var pendingDisplayRelease: java.util.concurrent.Future<*>? = null
    private val displayReleaseLock = Any()

    private data class ParkedMap(
        val displayId: Int,
        val localDisplay: VirtualDisplay?,
        val pkg: String,
        val taskId: String,
    )

    /**
     * Apps that decide their layout once per process. WeChat on the supersampled display turns on its two-pane layout (Activity
     * Embedding split rules registered at process start) and keeps it after the session: on the phone the chat list and the
     * conversation then share the narrow screen (S24, 2026-11-29: LauncherUI and EmptyActivity each 720 of 1440 px). Removing the
     * task does not reset it, only a new process does, so the process is restarted after disconnect.
     * On the car the two panes appear only when the process starts on the ordinary app display and the task then moves to the
     * supersampled one (S24 on ChairPlay 2026-11-29: cold start on the supersampled display, resizing it, or bouncing the task
     * between displays all stayed single-pane; start on the app display + move-stack split 1314 | 1314 at 2628 px). That is the
     * path the first test took by switching supersampling on while WeChat ran. [stageOnAppDisplay] does it on purpose.
     */
    private val LAYOUT_LATCHING_PACKAGES = setOf("com.tencent.mm")

    /** Latching apps that ran on the supersampled display this session; their background processes are killed after disconnect. */
    private val layoutLatchedPackages: MutableSet<String> =
        java.util.concurrent.ConcurrentHashMap
            .newKeySet()

    /**
     * Runs on the disconnect background task after the car tasks are gone. `am kill` only kills processes in the background, so a
     * WeChat that is open on the phone or holds a call (foreground service) is left alone, and its push process keeps messages
     * coming. The kill is read back, with one retry while the process state settles after the task removal.
     */
    private fun resetLatchedLayouts() {
        val packages = layoutLatchedPackages.toList()
        layoutLatchedPackages.clear()
        for (pkg in packages) restartForLayout(pkg, "the phone layout")
    }

    /**
     * First supersampled launch of a latching app this session: restart its process if it runs in the background, start it on
     * the ordinary app display, wait for its task and move that task to the supersampled display. Returns true when the task
     * ended up there (the caller then only brings it to the front); false leaves the normal launch path to it.
     */
    private fun stageOnAppDisplay(component: ComponentName): Boolean {
        val pkg = component.packageName
        if (appDisplayId < 0 || appHiDisplayId < 0) return false
        if (!restartForLayout(pkg, "the tablet layout on the car")) {
            logSink?.invoke("LAUNCHER: $pkg still running (in use on the phone?) - launching without the two-pane staging")
            return false
        }
        val started =
            Shell.exec(
                "am start $LAUNCHER_INTENT -n ${component.flattenToShortString().asShellArgument()} --display $appDisplayId -f 0x18000000",
                timeoutMs = 8000,
            )
        if (!started.ok) return false
        val deadline = SystemClock.uptimeMillis() + STAGE_WAIT_MS
        var taskId: String? = null
        while (taskId == null && SystemClock.uptimeMillis() < deadline) {
            Thread.sleep(250)
            taskId = tasksOf(taskIdsByDisplayPkg(), pkg, appDisplayId).firstOrNull { it.all(Char::isDigit) }
        }
        if (taskId == null) {
            logSink?.invoke("LAUNCHER: $pkg did not show up on the app display within ${STAGE_WAIT_MS}ms - no two-pane staging")
            return false
        }
        Shell.exec("am display move-stack $taskId $appHiDisplayId", timeoutMs = 4000)
        val moved = tasksOf(taskIdsByDisplayPkg(), pkg, appHiDisplayId).contains(taskId)
        logSink?.invoke("LAUNCHER: $pkg started on the app display and moved to the supersampled display (task $taskId, moved=$moved)")
        return moved
    }

    private const val STAGE_WAIT_MS = 5_000L

    /**
     * Makes sure the app's main process is not running: kills it if it runs in the background (read back, one retry), so the next
     * start picks the layout again. Returns true when no process is left (also when none was running).
     */
    private fun restartForLayout(
        pkg: String,
        purpose: String,
    ): Boolean {
        val before = Shell.exec("pidof $pkg", timeoutMs = 2000).output.trim()
        if (before.isEmpty()) return true
        var after = before
        for (attempt in 0 until 2) {
            if (attempt > 0) Thread.sleep(1_000)
            Shell.exec("am kill $pkg", timeoutMs = 3000)
            after = Shell.exec("pidof $pkg", timeoutMs = 2000).output.trim()
            if (after != before) break
        }
        logSink?.invoke("LAUNCHER: restarting $pkg's main process for $purpose (killed=${after != before})")
        return after.isEmpty()
    }

    @Volatile private var parkedMap: ParkedMap? = null

    @Volatile private var detachingDisplays = emptySet<Int>()

    /** These displays are handled by detach/reconnect and must be excluded from residual cleanup. */
    fun preservedDisplayIds(): Set<Int> = detachingDisplays + listOfNotNull(parkedMap?.displayId)

    private class AttachArgs(
        val context: Context,
        val surface: Surface,
        val width: Int,
        val height: Int,
        val densityDpi: Int,
        @Volatile var receiverFps: Int,
        val log: (String) -> Unit,
    )

    /** The running session's attach arguments, for [requestRelayout]; null when detached. */
    @Volatile private var lastAttach: AttachArgs? = null

    @Volatile private var stoppingComposer: DualDisplayComposer? = null
    private val relayoutGeneration =
        java.util.concurrent.atomic
            .AtomicInteger()
    private val relayoutLock = Any()

    /**
     * Rebuilds the car screen at once after a setting that shapes it changed (dock size, dashboard layout; user
     * request 2026-12-06: these used to wait for the next connection). The protocol session and the encoder keep
     * running: the launcher is detached and attached again on the same encoder Surface, like a reconnect without
     * one. The navigation map is parked and comes back as on a reconnect; other apps on the car close (their tasks
     * are removed with the displays). Several changes within [RELAYOUT_SETTLE_MS] make one rebuild.
     */
    fun requestRelayout(
        reason: String,
        settleMs: Long = RELAYOUT_SETTLE_MS,
    ) {
        if (lastAttach == null || composer == null) return
        val gen = relayoutGeneration.incrementAndGet()
        Bg.run("car-relayout") {
            Thread.sleep(settleMs)
            if (gen != relayoutGeneration.get()) return@run
            synchronized(relayoutLock) {
                val a = lastAttach ?: return@run
                if (composer == null) return@run
                val dimmerActive = ScreenDimmer.isSessionActive()
                a.log("LAUNCHER: rebuilding the car screen live ($reason)")
                val ok = attach(a.context, a.surface, a.width, a.height, a.densityDpi, a.receiverFps, a.log)
                if (ok && dimmerActive) ScreenDimmer.setSessionActive(true)
                // A safe-area outline still showing goes onto the new compositor too.
                if (ok) refreshOverlayCard()
                a.log("LAUNCHER: live rebuild ${if (ok) "done" else "FAILED - reconnect to recover"}")
            }
        }
    }

    private const val RELAYOUT_SETTLE_MS = 600L

    /** Safe-area changes come in runs (a slider dragged, then nudged): one rebuild after the run, not one per release. */
    internal const val SAFETY_SETTLE_MS = 2_000L

    @Volatile
    private var calibrationOverlay: OverlayCard? = null
    private val calibrationGeneration =
        java.util.concurrent.atomic
            .AtomicInteger()

    /**
     * Live preview of unsaved safe-area values on the car (null clears it): the band controls avoid (orange, inside a green
     * line that follows the screen's corners) and what a rounded screen corner cuts off (red). Nothing is rebuilt until
     * the values are applied ([DisplayPrefs.applySafety]); the preview goes away after [CALIBRATION_MS] without a change.
     * Owner's request 2026-12-16: the first version showed for 6 s after each slider release, drew only a square frame
     * and rebuilt the car screen 2 s later, so the corners were never visible.
     */
    internal fun previewSafety(
        context: Context,
        safety: ScreenSafety?,
    ) {
        calibrationGeneration.incrementAndGet()
        previewTimeout.removeCallbacks(clearPreview)
        if (safety == null) {
            previewPending.set(null)
            clearPreview.run()
            return
        }
        if (lastAttach == null || composer == null) return
        previewPending.set(context.applicationContext to safety)
        previewTimeout.postDelayed(clearPreview, CALIBRATION_MS)
        // One worker draws the newest values; slider ticks that arrive meanwhile only replace them (a thread and a 4 MB
        // bitmap per tick made dragging slow)
        if (!previewRunning.compareAndSet(false, true)) return
        Bg.run("safety-preview") {
            try {
                while (true) {
                    val (ctx, wanted) = previewPending.getAndSet(null) ?: break
                    val gen = calibrationGeneration.get()
                    val a = lastAttach ?: break
                    val router = io.github.ezn24.droidcar.input.TouchRouter
                    val inner = wanted.canvas(a.width, a.height, router.reportedArea)
                    val c = wanted.controls(a.width, a.height, router.reportedArea, router.advisoryArea)
                    val radii =
                        FloatArray(4) { k ->
                            if (wanted.mode == SafetyMode.MANUAL) {
                                minOf(a.width, a.height) * (wanted.corners.getOrNull(k) ?: 0).coerceIn(0, 100) / 100f
                            } else {
                                0f
                            }
                        }
                    val slope = wanted.sideSlope(a.width, a.height)
                    val bitmap = calibrationBitmap(ctx, inner.width, inner.height, c.arcs?.edges ?: c, radii, slope) ?: continue
                    if (gen != calibrationGeneration.get()) continue
                    calibrationOverlay = OverlayCard(bitmap, 0f, 0f, inner.width.toFloat(), inner.height.toFloat())
                    refreshOverlayCard()
                }
            } finally {
                previewRunning.set(false)
            }
        }
    }

    private val previewPending =
        java.util.concurrent.atomic
            .AtomicReference<Pair<Context, ScreenSafety>?>()
    private val previewRunning =
        java.util.concurrent.atomic
            .AtomicBoolean(false)
    private val previewTimeout = android.os.Handler(android.os.Looper.getMainLooper())
    private val clearPreview =
        Runnable {
            if (calibrationOverlay != null) {
                calibrationOverlay = null
                refreshOverlayCard()
            }
        }

    private fun calibrationBitmap(
        context: Context,
        w: Int,
        h: Int,
        edges: ControlInsets,
        screenRadii: FloatArray,
        slope: EdgeShape? = null,
    ): android.graphics.Bitmap? {
        if (w <= 0 || h <= 0) return null
        val bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)

        fun roundRect(
            rect: android.graphics.RectF,
            r: FloatArray,
        ) = android.graphics.Path().apply {
            // A single corner may take the whole short side (100 %); Skia scales radii down where two do not fit a side
            val lim = minOf(rect.width(), rect.height())
            val (tl, tr, bl, br) = r.map { it.coerceIn(0f, lim) }
            addRoundRect(rect, floatArrayOf(tl, tl, tr, tr, br, br, bl, bl), android.graphics.Path.Direction.CW)
        }
        val whole = android.graphics.RectF(0f, 0f, w.toFloat(), h.toFloat())
        val screen = roundRect(whole, screenRadii)
        val inside =
            android.graphics.RectF(
                edges.left.toFloat(),
                edges.top.toFloat(),
                (w - edges.right).toFloat(),
                (h - edges.bottom).toFloat(),
            )
        // The controls' line runs parallel to a rounded screen corner (concentric), like the cards beside it
        val lineRadii =
            FloatArray(4) { k ->
                val dx = if (k % 2 == 0) inside.left else w - inside.right
                val dy = if (k < 2) inside.top else h - inside.bottom
                (screenRadii[k] - maxOf(dx, dy)).coerceAtLeast(0f)
            }
        val controls =
            roundRect(inside, lineRadii).apply {
                if (slope == null) return@apply

                // Sloped sides: the line runs straight from each side's top end to its bottom end
                fun l(y: Float) = (slope.leftAt(y.toInt()) ?: edges.left).toFloat()

                fun r(y: Float) = w - (slope.rightAt(y.toInt()) ?: edges.right).toFloat()
                val sides =
                    android.graphics.Path().apply {
                        moveTo(l(0f), 0f)
                        lineTo(r(0f), 0f)
                        lineTo(r(h.toFloat()), h.toFloat())
                        lineTo(l(h.toFloat()), h.toFloat())
                        close()
                    }
                val bounds =
                    android.graphics.RectF(
                        minOf(l(0f), l(h.toFloat())),
                        inside.top,
                        maxOf(r(0f), r(h.toFloat())),
                        inside.bottom,
                    )
                reset()
                addPath(roundRect(bounds, lineRadii))
                op(sides, android.graphics.Path.Op.INTERSECT)
                // A slope's top end can still lie in what a large screen corner cuts off
                op(screen, android.graphics.Path.Op.INTERSECT)
            }
        val cut =
            android.graphics.Path().apply {
                addRect(whole, android.graphics.Path.Direction.CW)
                op(screen, android.graphics.Path.Op.DIFFERENCE)
            }
        val band =
            android.graphics.Path(screen).apply { op(controls, android.graphics.Path.Op.DIFFERENCE) }
        canvas.drawPath(band, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FF9500.toInt() })
        canvas.drawPath(cut, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCFF3B30.toInt() })
        val stroke = maxOf(3f, h / 180f)
        canvas.drawPath(
            controls,
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = stroke
                color = 0xFF30D158.toInt()
            },
        )
        val text =
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.WHITE
                textSize = h / 18f
                setShadowLayer(4f, 0f, 1f, android.graphics.Color.BLACK)
            }
        val label = context.getString(io.github.ezn24.droidcar.R.string.safety_preview_label)
        // Centred at the bottom: at the top left it covered the dock's clock
        text.textAlign = android.graphics.Paint.Align.CENTER
        canvas.drawText(label, inside.centerX(), inside.bottom - stroke * 4, text)
        return bitmap
    }

    private const val CALIBRATION_MS = 60_000L

    /**
     * The user changed [pkg]'s map size (Map settings): applied to the map on the car right away when it is the one
     * showing (user request 2026-12-06). A phone map app gets its new display density (the app recreates its activity;
     * Amap's car edition loses its route on that, as on any density change); a car UI is told its new density.
     */
    fun onMapSizeChanged(pkg: String) {
        if (mapDisplayId < 0) return
        io.github.ezn24.droidcar.carapp.CarAppMapActivity
            .rescale(pkg)
        if (activeMapPackage != pkg) return
        val display = mapDisplayId
        Bg.run("map-density") { applyMapDensity(pkg, display) }
    }

    fun detach() {
        lastAttach = null
        mapWatchGeneration.incrementAndGet()
        AssistiveDot.detach()
        io.github.ezn24.droidcar.assist.AssistOverlayController
            .stop()
        io.github.ezn24.droidcar.notifications.NotificationBannerController
            .clear()
        MediaCard.clear()
        dockPopupOverlays.clear()
        hintOverlay = null
        notificationOverlay = null
        pageDotsCard = null
        pageDotsShowing = false
        assistCoversDashboard = false
        ScreenDimmer
            .detach()
        // Restore the orientation policy (false = follow app requests, the system default).
        //
        // **Must be asynchronous and without read-back**: detach is triggered by disconnect() on the UI thread, and every
        // `Shell.exec` here is a Shizuku newProcess + process wait (~100ms each, up to several
        // seconds of timeout on errors). Three displays x (set+get) = 6 round trips are enough to trigger an ANR (measured 2026-10-18:
        // "app not responding" popped up repeatedly after a manual disconnect). It is now posted once to the background without read-back -
        // this is the **cleanup** path: a failure only leaves a stray orientation policy and does not affect session correctness;
        // only the setup path (applyIgnoreOrientationRequest) needs read-back verification.
        //
        // Timing: displays are released right after posting, but the background task runs concurrently with the release - to make sure the
        // command
        // hits a **still-alive displayId**, the id strings are taken synchronously here and the commands are queued at posting time;
        // if a display was already released (id invalid) the command merely errors and does not affect later sessions (it is set again
        // when the next round creates it).
        val orientationIds = intArrayOf(appDisplayId, appHiDisplayId, mapDisplayId, mediaDisplayId).filter { it >= 0 }
        if (orientationIds.isNotEmpty()) {
            Bg.run("orientation-cleanup") {
                orientationIds.forEach { runCatching { setIgnoreOrientationRequest(it, false, verify = false) } }
            }
        }
        // Leave the map on its virtual display so Android never brings it to the phone's foreground.
        val svc = if (displaysViaService) CarInputClient.service else null
        val vehicleDisplays = listOf(appDisplayId, appHiDisplayId, mapDisplayId).filter { it >= 0 }
        val localDisplays =
            listOfNotNull(dockDisplay, appDisplay, appHiDisplay, mapDisplay, mediaDisplay)
                .associateBy { it.display.displayId }
        val releaseIds =
            buildSet {
                if (displaysViaService) {
                    listOf(dockDisplayId, appDisplayId, appHiDisplayId, mapDisplayId, mediaDisplayId).filterTo(this) { it >= 0 }
                }
                addAll(localDisplays.keys)
                if (assistDisplayId >= 0) add(assistDisplayId)
            }
        val oldMapDisplay = mapDisplayId
        val oldMapPackage = activeMapPackage
        val ownCtx = appContextRef
        displaysViaService = false
        assistDisplayId = -1
        if (releaseIds.isNotEmpty()) {
            synchronized(displayReleaseLock) {
                val previousRelease = pendingDisplayRelease
                detachingDisplays = detachingDisplays + releaseIds
                pendingDisplayRelease =
                    Bg.pool.submit {
                        runCatching { previousRelease?.get() }
                        val service = svc ?: CarInputClient.service
                        var retained: ParkedMap? = null
                        try {
                            val snapshot = readTaskSnapshot()
                            retained = retainMapTask(ownCtx, oldMapPackage, oldMapDisplay, vehicleDisplays, snapshot, localDisplays)
                            if (retained != null) {
                                val previous = parkedMap
                                parkedMap = retained
                                scheduleParkedMapExpiry(retained)
                                if (previous != null && previous.displayId != retained.displayId) releaseParkedMap(previous)
                                val surfaceDetached =
                                    runCatching {
                                        retained.localDisplay?.let {
                                            it.setSurface(null)
                                            true
                                        }
                                            ?: (service?.detachDisplaySurface(retained.displayId) == true)
                                    }.getOrDefault(false)
                                logSink?.invoke(
                                    "MAP: parked task #${retained.taskId} on virtual display ${retained.displayId}, surface detached=$surfaceDetached",
                                )
                            }
                            rememberCarTasks(snapshot.orEmpty(), releaseIds, ownCtx)
                            var removed = 0
                            for (display in releaseIds) {
                                for ((pkg, ids) in snapshot?.get(display).orEmpty()) {
                                    if (pkg == ownCtx?.packageName) continue
                                    for (id in ids) {
                                        if (id != retained?.taskId && removeTask(id)) removed++
                                    }
                                }
                            }
                            logSink?.invoke("LAUNCHER: removed $removed non-retained head-unit tasks before disconnect")
                            resetLatchedLayouts()
                        } finally {
                            for (id in releaseIds) {
                                if (id == retained?.displayId) continue
                                runCatching { localDisplays[id]?.release() ?: service?.releaseDisplay(id) }
                            }
                            synchronized(displayReleaseLock) { detachingDisplays = detachingDisplays - releaseIds }
                            // Virtual device of this session; deferred by the service while a parked map remains on it
                            runCatching { service?.closeVirtualDevice() }
                        }
                        ownCtx?.let { purgeRememberedTasks(it) }
                    }
            }
        }
        appContextRef = null
        watchdogActive = false
        // Restore the letterbox aspect ratio to the system default (do not leave session tuning in the system).
        // **Must run in the background**: it is a shell command (timeout cap 6s), and detach may be triggered by the main thread
        // or the Shizuku callback thread; the 2026-10-22 K60E log shows "SHELL: WARNING main-thread call to
        // shell (#1) cmd=cmd window reset-letterbox-style aspectRatio".
        Bg.run("letterbox-reset") {
            runCatching { Shell.exec("cmd window reset-letterbox-style aspectRatio") }
        }
        DockPrefs.removeListener(glassPrefsListener)
        io.github.ezn24.droidcar.ui.WallpaperStore
            .removeListener(glassWallpaperListener)
        composer?.let { stoppingComposer = it }
        runCatching { composer?.stop() }
        composer = null
        controls = ControlInsets()
        slopedEdge = null
        dockInsets = ControlInsets()
        manualArea = null
        marginSurface?.release()
        marginSurface = null
        dockDisplay = null
        appDisplay = null
        appHiDisplay = null
        mapDisplay = null
        mediaDisplay = null
        mediaDisplayId = -1
        mediaPaneOpen = false
        dashboardPageAnimating = false
        dashboardUserDragging = false
        activeMapComponent = null
        activeMediaComponent = null
        dockDisplayId = -1
        appDisplayId = -1
        appHiDisplayId = -1
        gridDisplayId = -1
        ChatMode.forget()
        synchronized(runningApps) { runningApps.clear() }
        notifyRunningAppsChanged()
        mapDisplayId = -1
        split = DashboardSplit(DASH_SPLIT_DEFAULT_FRACTION, -1f, 0, 0)
        mapDisplayW = 0
        mapDisplayH = 0
        appDisplayW = 0
        appDisplayH = 0
        appHiDisplayW = 0
        appHiDisplayH = 0
        appAreaWidth = 0
        appAreaHeight = 0
        mapFullscreen = false
        refreshDockSolid()
        // The hint card is session state: cleared together when the displays are torn down (the compositor has stopped, and the card
        // texture dies with the GL context)
        LetterboxHintController.clear()
        if (dashboardMode) {
            dashboardMode = false
            notifyDashboard()
        }
        dockWidthPx = 0
        dockHeightPx = 0
        appHeightPx = 0
        dockAtBottom = false
        dockOnRight = false
        splitVertical = false
        dashLayout = DashLayout.SIDE_BY_SIDE
        hiScale = 1f
        hiFullWidth = false
        hiCanBeWide = false
        streamWidthPx = 0
        streamHeightPx = 0
    }

    private fun retainMapTask(
        context: Context?,
        pkg: String?,
        mapDisplay: Int,
        vehicleDisplays: List<Int>,
        snapshot: Map<Int, Map<String, List<String>>>?,
        localDisplays: Map<Int, VirtualDisplay>,
    ): ParkedMap? {
        if (pkg == null || context == null) return null
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_RETAINED_MAP, null)
        val task =
            if (snapshot == null) {
                // A failed dumpsys is not proof that the active task is gone. Keep its known dedicated display.
                val id = retainedMapId(saved?.takeIf { it.startsWith("$pkg:") })
                if (id != null && mapDisplay > 0) id to mapDisplay else null
            } else {
                findMapTask(snapshot, pkg, mapDisplay, vehicleDisplays, saved)
            }
        val (id, display) = task ?: return null
        if (display !in vehicleDisplays) return null
        prefs.edit().putString(KEY_RETAINED_MAP, "$pkg:$id").apply()
        return ParkedMap(display, localDisplays[display], pkg, id)
    }

    /**
     * Releases the parked map (removing its task, so a navigation left running stops talking) once the disconnect
     * work has finished. Called on a user disconnect and when a park expires.
     */
    fun releaseParkedMap(reason: String) {
        val handoff = pendingDisplayRelease
        Bg.run("release-parked-map") {
            runCatching { handoff?.get(10, java.util.concurrent.TimeUnit.SECONDS) }
            val parking = parkedMap ?: return@run
            releaseParkedMap(parking)
            logSink?.invoke("MAP: released parked task #${parking.taskId} on display ${parking.displayId} ($reason)")
        }
    }

    /** A car-side end keeps the map for [PARKED_MAP_TTL_MS]; not reconnected by then = the trip is over. */
    private fun scheduleParkedMapExpiry(parking: ParkedMap) {
        Bg.run("parked-map-expiry") {
            try {
                Thread.sleep(PARKED_MAP_TTL_MS)
            } catch (_: InterruptedException) {
                return@run
            }
            if (parkedMap == parking) releaseParkedMap("not reconnected within ${PARKED_MAP_TTL_MS / 60_000} min")
        }
    }

    private fun releaseParkedMap(parking: ParkedMap) {
        // If the map was not moved (e.g. the default was changed), remove only this exact old car task.
        // Public fallback displays can otherwise raise their old contents onto the phone when released.
        val remaining = taskIdsOnDisplayPkg(parking.pkg, parking.displayId)
        if (parking.taskId in remaining) removeTask(parking.taskId)
        val released =
            runCatching {
                parking.localDisplay?.let {
                    it.release()
                    true
                }
                    ?: (CarInputClient.service?.releaseDisplay(parking.displayId) == true)
            }.getOrDefault(false)
        if (released && parkedMap == parking) parkedMap = null
    }

    private fun startOn(
        displayId: Int,
        component: String,
    ): Boolean {
        if (displayId < 0) return false
        val result =
            Shell.exec(
                "am start -n ${component.asShellArgument()} --display $displayId --windowingMode 1",
                timeoutMs = 8000,
            )
        return result.ok && result.output.contains("Starting:", ignoreCase = true)
    }

    /**
     * Back to desktop: bring the GridActivity task to the foreground (background apps kept); the compositor switches back to the display
     * hosting the desktop.
     *
     *  The shell launch must be asynchronous: callers (dock back-to-desktop / desktop pager settling) are all on the main thread,
     * and waiting synchronously on the shell with a worst-case 8s timeout is enough for an ANR (main-thread call warning triggered
     * 2026-10-21). */
    // ---- App open / close transitions (see DualDisplayComposer.TransitionSpec) ----

    /** Icon that is opening an app right now: package -> rect in stream coordinates (set by the desktop / dock). */
    @Volatile
    private var pendingOrigin: Triple<String, android.graphics.RectF, Long>? = null

    /** Where each app of this session was opened from on the desktop, to shrink it back there. */
    private val desktopOrigins = java.util.concurrent.ConcurrentHashMap<String, android.graphics.RectF>()

    /** The app shown in the app area (last successful launch); the one that shrinks away on Home. */
    @Volatile
    private var frontPackage: String? = null

    /** Called by the desktop or the dock right before it launches [pkg] from [iconRect] (stream coordinates). */
    fun noteLaunchOrigin(
        pkg: String,
        iconRect: android.graphics.RectF?,
        fromDesktop: Boolean,
    ) {
        if (iconRect == null) return
        pendingOrigin = Triple(pkg, android.graphics.RectF(iconRect), SystemClock.uptimeMillis())
        if (fromDesktop) desktopOrigins[pkg] = android.graphics.RectF(iconRect) else desktopOrigins.remove(pkg)
    }

    /** A view of the desktop (grid display) in stream coordinates, top-left origin. */
    fun gridViewRect(view: android.view.View): android.graphics.RectF? {
        if (!view.isAttachedToWindow || view.width <= 0) return null
        val at = IntArray(2)
        view.getLocationInWindow(at)
        val scale = gridScale().coerceAtLeast(1f)
        val offsetX = displayOriginX(gridDisplayId).toFloat()
        return android.graphics.RectF(
            offsetX + at[0] / scale,
            at[1] / scale,
            offsetX + (at[0] + view.width) / scale,
            (at[1] + view.height) / scale,
        )
    }

    /** A view of the dock in stream coordinates (the dock display is 1:1 with the stream, at the bottom when the dock is). */
    fun dockViewRect(view: android.view.View): android.graphics.RectF? {
        if (!view.isAttachedToWindow || view.width <= 0) return null
        val at = IntArray(2)
        view.getLocationInWindow(at)
        val dy = if (dockAtBottom) appHeightPx.toFloat() else 0f
        return android.graphics.RectF(
            at[0] + dockLeftPx.toFloat(),
            at[1] + dy,
            (at[0] + dockLeftPx + view.width).toFloat(),
            at[1] + dy + view.height,
        )
    }

    private fun takeLaunchOrigin(pkg: String): android.graphics.RectF? {
        val origin = pendingOrigin?.takeIf { it.first == pkg && SystemClock.uptimeMillis() - it.third < 3_000L }
        pendingOrigin = null
        return origin?.second
    }

    /** Icon corner radius in stream pixels for a rect of that size (AppIcons rounds about 22% of the side). */
    private fun iconRadiusOf(rect: android.graphics.RectF?) = rect?.let { minOf(it.width(), it.height()) * 0.22f } ?: 0f

    private fun prepareClose() {
        val pkg = frontPackage ?: return
        // Already on the desktop / dashboard (also the full-screen map, drawn over it): nothing to close
        if (appAreaDisplay == gridDisplayId || mapFullscreen) return
        val rect =
            (if (!dashboardMode) desktopOrigins[pkg] else null)
                ?: DockActivity.iconRect(pkg)
        composer?.prepareTransition(DualDisplayComposer.TransitionSpec(opening = false, rect = rect, iconRadius = iconRadiusOf(rect)))
    }

    fun goGrid() {
        prepareClose()
        val grid = if (gridDisplayId >= 0) gridDisplayId else appDisplayId
        val pkg = appContextRef?.packageName ?: return
        Bg.run("go-grid") {
            if (!startOn(grid, "$pkg/${GridActivity::class.java.name}")) Log.w(TAG, "back to desktop failed")
            // Leaving a chat app: remove the chat density (the desktop is on the supersampled display and chat apps are mostly on the app
            // display, so the desktop does not flicker on restore)
            ChatMode.restore { logSink?.invoke(it) }
        }
        composer?.requestActiveApp(appHiDisplayId >= 0 && grid == appHiDisplayId)
        appAreaDisplay = grid
        // A hint on the desktop is meaningless (the top is not a third-party app), so collapse it directly
        LetterboxHintController.clear()
    }

    // ---- Dashboard (split) and the home-key mode cycle ----
    //
    // Home-key semantics (user-defined): app -> dashboard; desktop -> dashboard; dashboard -> desktop.
    // Dashboard = left half of the app area is the map tile (map display resized to the tile size), right half is the
    // GridActivity music card; the map task stays on the map display, and fullscreen <-> split only resizes without migrating,
    // so navigation and other app state is not lost.

    /**
     * The dock's home key: mode cycle (dashboard <-> desktop; app / fullscreen map -> dashboard).
     * Note mapFullscreen must be reset first - the routing gate depends on it, and forgetting to reset would keep sending desktop touches
     * into the already hidden map display (measured: root cause of "desktop cannot be tapped although the log shows injection succeeded").
     */

    /**
     * Incoming call: bring the dashboard's card side forward so the call card is visible (fullscreen map or app ->
     * dashboard, a player in the media pane -> card). Background thread, like the dock's home key.
     */
    fun showDashboardForCall() {
        if (isMediaPaneVisible()) closeMediaPane()
        when {
            mapFullscreen -> {
                setMapFullscreen(false)
                showDashboard()
            }

            !dashboardMode -> showDashboard()
        }
    }

    /** What a key of the car itself asks for, see [io.github.ezn24.droidcar.airplay.CarScreenRequest]. Background thread. */
    internal fun openForCar(wanted: io.github.ezn24.droidcar.airplay.CarScreenRequest) {
        val ctx = appContextRef ?: return
        when (wanted) {
            io.github.ezn24.droidcar.airplay.CarScreenRequest.MAP ->
                if (!mapFullscreen) activeMapComponent?.let(::launchApp)
            // The app that plays now, else the default music app (owner, 2026-12-31: not the dashboard)
            io.github.ezn24.droidcar.airplay.CarScreenRequest.MUSIC ->
                listOfNotNull(
                    io.github.ezn24.droidcar.media.MediaSessionsState.nowPlaying
                        ?.pkg,
                    DefaultMusicPrefs.chosen(ctx),
                ).firstNotNullOfOrNull { ctx.packageManager.getLaunchIntentForPackage(it)?.component }
                    ?.let(::launchApp)
            io.github.ezn24.droidcar.airplay.CarScreenRequest.PHONE ->
                if (io.github.ezn24.droidcar.call.CallState.current != null) {
                    showDashboardForCall()
                } else {
                    val dialer = ctx.getSystemService(android.telecom.TelecomManager::class.java)?.defaultDialerPackage
                    dialer?.let { ctx.packageManager.getLaunchIntentForPackage(it)?.component }?.let(::launchApp)
                }
        }
        logSink?.invoke("LAUNCHER: the car asked for $wanted")
    }

    fun onHomePressed() {
        DockActivity.closeVolume()
        when {
            mapFullscreen -> {
                setMapFullscreen(false)
                showDashboard()
            }

            dashboardMode -> showDesktop()
            else -> showDashboard()
        }
    }

    /**
     * Enter the dashboard: map display shrinks back to the tile, the default map takes the display (launched if missing), the desktop
     * switches to the split layout.
     */
    fun showDashboard() {
        returnToDashboardOnExit = false
        syncDashboard(true)
        goGrid()
        composer?.requestActiveApp(appHiDisplayId >= 0 && gridDisplayId == appHiDisplayId)
        appAreaDisplay = gridDisplayId
        logSink?.invoke("LAUNCHER: dashboard mode (map tile + music card)")
    }

    /**
     * The single reconciliation point of dashboard mode: set dashboardMode -> notify (dock icon / GridActivity pager)
     * -> on entry ensure the map task and switch to SPLIT, on exit hide the tile.
     * Pager swiping only previews the tile displacement (showMapTile); state is always reconciled here when it settles (IDLE).
     */
    fun syncDashboard(dashboard: Boolean) {
        val changed = dashboardMode != dashboard
        dashboardMode = dashboard
        if (changed) {
            dashboardPageAnimating = true
            // On entry first put the map off-screen; on exit keep the map until the whole page has slid out.
            if (dashboard) setTileSlide(1f)
            composer?.setTileLayout(DualDisplayComposer.TileLayout.SPLIT)
            notifyDashboard()
        }
        if (dashboard) {
            prepareDashboardMap()
        } else if (!dashboardPageAnimating) {
            composer?.setTileLayout(DualDisplayComposer.TileLayout.HIDDEN)
        }
    }

    private fun prepareDashboardMap() {
        val target = mapDisplayId
        if (target < 0) return
        Bg.run("dashboard-enter") {
            if (target != mapDisplayId || !dashboardMode) return@run
            if (mapFullscreen) setMapFullscreen(false)
            resizeMapDisplay(fullscreen = false)
            ensureMapTask()
        }
    }

    /** Swipe preview: only toggles tile visibility (does not touch dashboardMode / listeners); reconciled by syncDashboard once settled. */
    fun showMapTile() {
        composer?.setTileLayout(DualDisplayComposer.TileLayout.SPLIT)
    }

    /**
     * Back to the plain desktop: hide the map layer and leave the dashboard; the desktop restores the full-width icon grid (map task kept).
     */
    fun showDesktop() {
        returnToDashboardOnExit = false
        syncDashboard(false)
        goGrid()
        logSink?.invoke("LAUNCHER: desktop mode (icon grid)")
    }

    /**
     * Map display fullscreen <-> split: dynamically resizes the map display to the target size (fullscreen = app area, split = tile
     * display size);
     * the map app on the display receives a configuration change from the system and relayouts (the task is not migrated, so navigation
     * state stays continuous).
     * The compositor switches layout in step: after the resize the map display content is the target-region content, mapped whole with no
     * cropped sampling.
     */
    fun setMapFullscreen(fullscreen: Boolean) {
        if (mapDisplayId < 0) return
        // When opening the fullscreen map from the app page, clear the dashboard slide-out progress so touches can hit the map display.
        if (fullscreen) setTileSlide(0f)
        if (mapFullscreen == fullscreen) return
        mapFullscreen = fullscreen
        refreshDockSolid()
        // Binder / screen-configuration operations are always serialized in the background; on fast toggling only the latest target is
        // applied.
        mapResizeExecutor.execute { resizeMapDisplay(mapFullscreen) }
        composer?.setTileLayout(
            if (fullscreen) {
                DualDisplayComposer.TileLayout.FULLSCREEN
            } else {
                DualDisplayComposer.TileLayout.SPLIT
            },
        )
        notifyMapLayout()
        logSink?.invoke("LAUNCHER: map display ${if (fullscreen) "fullscreen" else "split"}")
        // After the map display resize the letterbox inner/outer frames change: re-probe on fullscreen; the split tile is too small to hint
        if (fullscreen) {
            appContextRef?.let {
                // The resize has taken effect and the target is the map display (no need to wait for the compositor to switch layout)
                LetterboxHintController.scheduleProbe(
                    it,
                    "map fullscreen",
                    displayIdHint = mapDisplayId,
                    pkg = activeMapComponent?.packageName,
                )
            }
        } else {
            LetterboxHintController.clear()
        }
    }

    /**
     * Resizes the map display to the target layout size (idempotent: no call when the size is unchanged - every resize triggers a
     * configuration change / relayout
     * of the app on the display, so avoid it when possible). When Shizuku is not bound or the call fails the current size is kept,
     * and the compositor's whole-picture mapping still holds (only the map UI density and visible area temporarily do not match).
     */
    private val mapResizeExecutor =
        java.util.concurrent.Executors
            .newSingleThreadExecutor()

    /** Keep the current tasks and surfaces. The same queue also serializes changes to map fullscreen. */
    fun applyMapShare() {
        val session = lastAttach ?: return
        val renderer = composer ?: return
        mapResizeExecutor.execute {
            if (lastAttach !== session || composer !== renderer) return@execute
            val percent = DisplayPrefs.mapShare(session.context)
            applySplit(renderer, percent)
        }
    }

    @Synchronized
    private fun applySplit(
        renderer: DualDisplayComposer,
        percent: Int,
    ) {
        if (composer !== renderer || lastAttach == null || appAreaWidth <= 0 || appAreaHeight <= 0) return
        val next = splitFor(percent)
        if (next == split) return
        val previous = mediaAppBounds()
        val pane =
            io.github.ezn24.droidcar.render.mediaPaneBounds(
                appRightPx,
                appAreaHeight,
                appLeftPx,
                next.center,
                splitVertical,
                dashboardPanesSwapped,
            )
        val factor = mediaSupersampleFor(pane.width)
        val mediaId = mediaDisplayId

        fun mediaResize(
            width: Int,
            height: Int,
            scale: Int,
        ): Boolean {
            if (mediaId < 0) return true
            if (lastAttach == null || composer !== renderer || mediaDisplayId != mediaId) return false
            val w = width * scale
            val h = height * scale
            val dpi = MAP_DISPLAY_DPI * scale
            return runCatching {
                if (displaysViaService) {
                    if (CarInputClient.service?.resizeDisplay(mediaId, w, h, dpi) != true) return false
                } else {
                    val display = mediaDisplay ?: return false
                    display.resize(w, h, dpi)
                }
                renderer.resizeMediaInput(w, h)
                true
            }.getOrDefault(false)
        }
        if (!mediaResize(pane.width, pane.height, factor)) {
            logSink?.invoke("LAUNCHER: media resize failed, keeping current split")
            return
        }
        if (composer !== renderer || lastAttach == null) return
        if (!mapFullscreen && mapDisplayId >= 0) {
            resizeMapDisplay(false, next)
            if (mapDisplayW != next.width || mapDisplayH != next.height) {
                mediaResize(previous.width, previous.height, mediaSupersample)
                logSink?.invoke("LAUNCHER: map resize failed, restoring previous split")
                return
            }
        }
        if (composer !== renderer || lastAttach == null) return
        mediaSupersample = factor
        split = next
        notifyMapLayout()
        renderer.requestDecoderRefresh()
        logSink?.invoke("LAUNCHER: live split map=${next.width}x${next.height} media=${pane.width}x${pane.height} scale=$factor")
    }

    @Synchronized
    private fun resizeMapDisplay(
        fullscreen: Boolean,
        target: DashboardSplit = split,
    ) {
        val id = mapDisplayId
        if (id < 0) return
        val w = if (fullscreen) appAreaWidth else target.width
        val h = if (fullscreen) appAreaHeight else target.height
        if (w <= 0 || h <= 0 || (w == mapDisplayW && h == mapDisplayH)) return
        runCatching {
            val applied =
                if (displaysViaService) {
                    // Trusted form: shell-side resize
                    val svc = CarInputClient.service ?: return@runCatching
                    svc.resizeDisplay(id, w, h, MAP_DISPLAY_DPI)
                } else {
                    // Fallback form: the display was created by this app, so use the app-side public API directly - the shell
                    // has no resize permission on displays created by others (token owner check)
                    val display = mapDisplay ?: return@runCatching
                    display.resize(w, h, MAP_DISPLAY_DPI)
                    true
                }
            if (applied) {
                mapDisplayW = w
                mapDisplayH = h
                // The consumer-side buffer size must be synced - otherwise the new-size content is drawn into the top-left of the old
                // buffer
                // (tile content shifted left, width reduced to the ratio value, right side all black)
                composer?.resizeMapInput(w, h)
                logSink?.invoke(
                    "LAUNCHER: map display resize -> ${w}x$h@${MAP_DISPLAY_DPI}dpi (${if (fullscreen) "fullscreen" else "split"})",
                )
                if (activeMapComponent?.packageName in NEEDS_RESIZE_NUDGE) nudgeResize(id, w, h)
            }
        }
    }

    /**
     * Resize-then-back "nudge": tries to make a survived (non-restarted) map activity's native
     * renderer re-measure for the size it is already at, see [NEEDS_RESIZE_NUDGE]. Best-effort -
     * swallows failures, since the display may already be gone by the time it fires.
     */
    private fun nudgeResize(
        id: Int,
        w: Int,
        h: Int,
    ) {
        fun apply(
            nw: Int,
            nh: Int,
        ) {
            runCatching {
                if (displaysViaService) {
                    CarInputClient.service?.resizeDisplay(id, nw, nh, MAP_DISPLAY_DPI)
                } else {
                    mapDisplay?.resize(nw, nh, MAP_DISPLAY_DPI)
                }
            }
            composer?.resizeMapInput(nw, nh)
        }
        nudgeExecutor.execute {
            Thread.sleep(150)
            if (mapDisplayId != id || mapDisplayW != w || mapDisplayH != h) return@execute
            apply(w - 2, h)
            Thread.sleep(80)
            if (mapDisplayId != id || mapDisplayW != w || mapDisplayH != h) return@execute
            apply(w, h)
            logSink?.invoke("LAUNCHER: map display resize-nudge for ${activeMapComponent?.packageName} ($id)")
        }
    }

    /**
     * Launch a map app onto the map display (fullscreen form): resize the map display -> launch -> compositor fullscreen layout.
     * Switching between map apps (Amap <-> Baidu) also happens on the same display, and the old task is cleared (mutually exclusive).
     */
    private fun launchMapOnMapDisplay(component: ComponentName): Boolean {
        if (!switchMap(component)) return false
        dashboardUserDragging = false
        dashboardPageAnimating = false
        dashboardMode = false
        notifyDashboard()
        setMapFullscreen(true)
        return true
    }

    /** A singleTask app may ignore the launch display, so first move the existing head-unit task to the target display. */
    private fun reuseVehicleTask(
        pkg: String,
        target: Int,
    ): Boolean {
        val tasks = taskIdsByDisplayPkg()
        if (tasksOf(tasks, pkg, target).isNotEmpty()) return true
        val sources = listOf(appDisplayId, appHiDisplayId, mapDisplayId, mediaDisplayId)
        val task =
            sources
                .asSequence()
                .filter { it > 0 && it != target }
                .flatMap { tasksOf(tasks, pkg, it).asSequence() }
                .firstOrNull() ?: return false
        val moved = Shell.exec("am display move-stack $task $target", timeoutMs = 4000)
        return moved.ok && task in taskIdsOnDisplayPkg(pkg, target)
    }

    /** List of task IDs of a given package on a given display (used for clearing a display). */
    private fun taskIdsOnDisplayPkg(
        pkg: String,
        displayId: Int,
    ): List<String> = tasksOf(taskIdsByDisplayPkg(), pkg, displayId)

    /**
     * A call app that opened its call screen on a car app display (the answer action started it on the focused display)
     * goes back to the phone, so the dashboard call card stays visible. Background thread. Returns the number of tasks moved.
     */

    /** The media pane currently shows the call app opened from the call card (closed again when the call ends). */
    @Volatile
    var callAppInMediaPane: String? = null
        private set

    /**
     * Tap on the call card: open the call app's call screen in the dashboard media pane (the notification's tap target on the
     * media display). A call screen moved to the phone on answer is reused by the system on the phone, so it is moved over
     * afterwards. Background thread.
     */
    fun openCallAppInMediaPane(
        context: Context,
        pkg: String,
        open: android.app.PendingIntent?,
    ): Boolean {
        val target = mediaDisplayId
        if (target < 0) return false
        val sent =
            open != null &&
                runCatching {
                    val options =
                        android.app.ActivityOptions
                            .makeBasic()
                            .setLaunchDisplayId(target)
                    if (android.os.Build.VERSION.SDK_INT >= 34) {
                        options.setPendingIntentBackgroundActivityStartMode(
                            android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                        )
                    }
                    open.send(context, 0, null, null, null, null, options.toBundle())
                    true
                }.getOrDefault(false)
        // No intent (ringtone-only call): the app's call screen is already open on the phone, move it over as it is
        val moved =
            !sent &&
                tasksOf(taskIdsByDisplayPkg(), pkg, 0)
                    .onEach { Shell.exec("am display move-stack $it $target", timeoutMs = 4000) }
                    .isNotEmpty()
        if (!sent && !moved) {
            val component = context.packageManager.getLaunchIntentForPackage(pkg)?.component ?: return false
            startMapApp(component, target, forceNewTask = false, extraArgs = "--windowingMode 1")
        }
        Thread.sleep(700)
        if (tasksOf(taskIdsByDisplayPkg(), pkg, target).isEmpty()) {
            for (task in tasksOf(taskIdsByDisplayPkg(), pkg, 0)) Shell.exec("am display move-stack $task $target", timeoutMs = 4000)
        }
        callAppInMediaPane = pkg
        mediaPaneOpen = true
        composer?.showMediaPane = true
        notifyMapLayout()
        logSink?.invoke(
            "CALL: call app $pkg -> media area display=$target via=${if (sent) {
                "notification"
            } else if (moved) {
                "moved"
            } else {
                "launcher"
            }}",
        )
        return true
    }

    /** Call ended: a call screen opened in the media pane makes way for the music card again. */
    fun closeCallAppInMediaPane() {
        if (callAppInMediaPane == null) return
        callAppInMediaPane = null
        if (mediaPaneOpen) closeMediaPane()
    }

    /**
     * An app that keeps a single task ignores `am start --display` while that task is on the phone: it stays there and the
     * car shows an empty black display (Douyin Lite on a Pixel 9 Pro XL, issue #9, 2026-12-17). Its task is moved over.
     */
    private fun bringFromPhone(
        pkg: String,
        target: Int,
    ) {
        Bg.run("app-from-phone") {
            for (delayMs in longArrayOf(900, 1_800)) {
                Thread.sleep(delayMs)
                if (frontPackage != pkg || appAreaDisplay != target) return@run
                val tasks = taskIdsByDisplayPkg()
                if (tasksOf(tasks, pkg, target).isNotEmpty()) return@run
                val onPhone = tasksOf(tasks, pkg, 0)
                if (onPhone.isEmpty()) continue
                val moved = onPhone.count { Shell.exec("am display move-stack $it $target", timeoutMs = 4000).ok }
                logSink?.invoke("LAUNCH($pkg): its task stayed on the phone, moved $moved of ${onPhone.size} to display $target")
                return@run
            }
        }
    }

    fun moveCallAppToPhone(pkg: String): Int {
        val displays = listOf(appDisplayId, appHiDisplayId, gridDisplayId).filter { it >= 0 }.distinct()
        if (displays.isEmpty()) return 0
        val byDisplay = taskIdsByDisplayPkg()
        var moved = 0
        for (display in displays) {
            for (task in tasksOf(byDisplay, pkg, display)) {
                if (Shell.exec("am display move-stack $task 0", timeoutMs = 4000).ok) moved++
            }
        }
        if (moved > 0) logSink?.invoke("CALL: moved $moved call-app task(s) of $pkg from the car display to the phone")
        return moved
    }

    /**
     * Launch a map app on a given display: try `am start -n` over the [mapLaunchCandidates] one by one.
     *
     * The explicit main activity of the car-version map (Amap `MainMapActivity`, Baidu `NaviAutoActivity`) may not exist on
     * some customized firmware / versions, and hard-coding a single point would leave the map display black with the log missing even a
     * `Starting:` line.
     * So when the first candidate fails it falls back to the launcher-resolved component, and every attempt is logged.
     */

    /**
     * Third-party apps launch the way "tapping a desktop icon" does (2026-11-18): on Android 12+, for a task started with MAIN+LAUNCHER,
     * pressing back at the root page only "moves it to the background" and keeps state; a bare `am start -n` launch finishes directly -
     * the map /
     * music app in the dashboard would exit entirely on a back press (user test).
     */
    private const val LAUNCHER_INTENT = "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER"

    /**
     * Called after the back key is sent to the map / media display (background thread): if that display became empty as a result (root
     * page moved to the background or finished),
     * bring it back at once - the dashboard map card / music area must not turn blank. Tasks launched with LAUNCHER are still in the
     * background,
     * and bringing them forward is a hot resume that loses no state.
     */

    /** Returns true when Back had left the pane empty (the app was at its root) and it was brought back. */
    fun restorePaneAfterBack(displayId: Int): Boolean {
        if (displayId < 0 || (displayId != mapDisplayId && displayId != mediaDisplayId)) return false
        Thread.sleep(600)
        if (displayHasVisibleTask(displayId)) return false
        logSink?.invoke("LAUNCHER: display $displayId has no visible task after back - bringing it to the foreground")
        if (displayId == mapDisplayId) {
            activeMapComponent?.let { switchMap(it) } ?: ensureMapTask()
        } else {
            activeMediaComponent?.let { startMapApp(it, displayId, forceNewTask = false, extraArgs = "--windowingMode 1") }
        }
        return true
    }

    /**
     * An app opened from the dock returns to the dashboard when it is backed out of (one opened from the desktop returns
     * to the desktop by itself). Cleared by any explicit mode change.
     */
    @Volatile
    var returnToDashboardOnExit = false

    /**
     * Whether the display has a visible task (parses the Task lines of dumpsys for visible=true). Treated as yes when unreadable, to avoid
     * a spurious launch.
     */
    private fun displayHasVisibleTask(displayId: Int): Boolean {
        // One binder call (RootTaskInfo.visible); the whole task dump only when that hidden API fails
        val visible = runCatching { CarInputClient.service?.visibleTaskCountOnDisplay(displayId) }.getOrNull() ?: -1
        if (visible >= 0) return visible > 0
        val dump = Shell.exec("dumpsys activity activities", timeoutMs = 4000).output
        val header = Regex("""^Display #$displayId\b""", RegexOption.MULTILINE).find(dump) ?: return true
        val rest = dump.substring(header.range.last)
        val end = Regex("""^Display #\d+""", RegexOption.MULTILINE).find(rest)?.range?.first ?: rest.length
        return Regex("""\* Task\{[^\n]*visible=true""").containsMatchIn(rest.substring(0, end))
    }

    /**
     * Map apps drawn too large at the map display's density: Amap's car edition sizes its panels for a car screen
     * (user report 2026-11-29; at 150 instead of 200 dpi its side panel went from ~465 to ~383 px wide on 1269x688).
     */
    private val SMALL_UI_MAPS = setOf("com.autonavi.amapauto")

    /**
     * Apps whose map activity survives a display move without restarting (handled via
     * android:configChanges, e.g. our Amap patch): their native map renderer may have set up its
     * camera/projection for the display it first drew on and not recompute it on a config-change
     * resize alone (user report 2026-12-11: traffic-light icons and the location puck's ground
     * halo rendered squashed after the phone->car handoff, while the host app's own layout -
     * panels, dock - looked fine). [resizeMapDisplay] gives these a tiny resize-then-back "nudge"
     * right after applying the real size, in case that is enough to make the renderer re-measure.
     */
    private val NEEDS_RESIZE_NUDGE = setOf("com.autonavi.minimap")

    private val nudgeExecutor =
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "map-resize-nudge").apply { isDaemon = true }
        }

    /**
     * Density override of the map display for [pkg], set before its launch: changing it under a running app
     * restarts the app's activity (Amap dropped its route). The override is kept by the display's unique id across
     * sessions, so every map launch sets or resets it explicitly. Background thread.
     */
    /** (map display id, density override) last verified by [applyMapDensity]. */
    @Volatile
    private var appliedMapDensity: Pair<Int, Int?>? = null

    private fun applyMapDensity(
        pkg: String,
        display: Int,
    ) {
        // The user's size for this map on this car (Connected cars page, user request 2026-12-06) wins over the built-in one
        val userScale =
            appContextRef?.let {
                io.github.ezn24.droidcar.cars.KnownCars
                    .carUiScale(it, pkg)
            }
        val want =
            when {
                userScale != null -> (MAP_DISPLAY_DPI * userScale).toInt().takeIf { it != MAP_DISPLAY_DPI }
                pkg in SMALL_UI_MAPS -> MAP_DISPLAY_DPI * 3 / 4
                else -> null
            }
        // Same display already verified at this density this session: skip the 1-3 shell round trips per map launch
        // (display ids are new each session, so the first launch still reads the persisted override)
        val known = appliedMapDensity
        if (known != null && known.first == display && known.second == want) return

        fun current() =
            Regex("""Override density: (\d+)""")
                .find(Shell.exec("wm density -d $display", timeoutMs = 3000).output)
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull()
        if (current() == want) {
            appliedMapDensity = display to want
            return
        }
        if (want ==
            null
        ) {
            Shell.exec("wm density reset -d $display", timeoutMs = 3000)
        } else {
            Shell.exec("wm density $want -d $display", timeoutMs = 3000)
        }
        val after = current()
        appliedMapDensity = if (after == want) display to want else null
        logSink?.invoke(
            "MAP: map display density for $pkg -> ${after ?: "default $MAP_DISPLAY_DPI"}${if (after != want) " (not applied)" else ""}",
        )
    }

    private fun openMapTask(
        component: ComponentName,
        target: Int,
    ): Boolean {
        // A reconnect can race the previous display's async release. Wait on this launch worker before looking for its task.
        val handoff = pendingDisplayRelease
        try {
            handoff?.get(10, java.util.concurrent.TimeUnit.SECONDS)
        } catch (_: java.util.concurrent.TimeoutException) {
            logSink?.invoke("MAP: previous display release is still pending")
            return false
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return false
        } catch (failure: java.util.concurrent.ExecutionException) {
            logSink?.invoke("MAP: previous display cleanup failed: ${failure.cause?.message}")
        }
        val context = appContextRef ?: return false
        if (target !in setOf(mapDisplayId, appDisplayId, appHiDisplayId)) return false
        val pkg = component.packageName
        val phoneRoute =
            if (target == mapDisplayId &&
                io.github.ezn24.droidcar.media.MediaListenerService
                    .navigating(pkg)
            ) {
                readTaskSnapshot()?.let { phoneRouteTask(it, pkg, true) }
            } else {
                null
            }
        // Car UI for the map: the app's Android Auto screen, hosted by DroidCar, instead of its phone activity
        if (target == mapDisplayId && phoneRoute == null) {
            io.github.ezn24.droidcar.carapp.CarUiMaps
                .serviceFor(context, pkg)
                ?.let { return openCarAppMap(context, it, target) }
        }
        if (target == mapDisplayId) applyMapDensity(pkg, target)
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_RETAINED_MAP, null)
        val snapshot = readTaskSnapshot() ?: return false
        val parked = parkedMap?.takeIf { it.pkg == pkg && it.displayId != target }
        val existing =
            findMapTask(snapshot, pkg, target, listOf(mapDisplayId, appDisplayId, appHiDisplayId), saved)
                // The parked task by its own number: the lookup missed it on a reconnect (issue #2, 2026-12-08)
                ?: parked?.let { it.taskId to it.displayId }
                ?: phoneRouteTask(snapshot, pkg, phoneRoute != null)?.takeIf { it == phoneRoute }?.let { it to 0 }
        if (existing != null) {
            val (id, display) = existing
            if (display != target) {
                val move = Shell.exec("am display move-stack $id $target", timeoutMs = 4000)
                if (!move.ok || id !in taskIdsOnDisplayPkg(pkg, target)) {
                    logSink?.invoke(
                        "MAP: task #$id could not move from display $display to $target (exit=${move.exitCode} ${move.output.take(120)})",
                    )
                    if (display == 0) return false
                    // A map left on an old car display that will not move never will: every later try failed the same way
                    // and the new map display stayed empty (blank card, then only Android's navigation buttons) for half
                    // an hour (Jetour T-1, issue #9). Its route is lost; a working map is worth more.
                    val parking = parkedMap?.takeIf { it.displayId == display }
                    if (parking != null) releaseParkedMap(parking) else removeTask(id)
                    if (parkedMap === parking) parkedMap = null
                    logSink?.invoke("MAP: closed the old $pkg task #$id, starting anew")
                    return startNewMap(component, target)
                }
            }
            if (display == target && !Shell.exec("am task focus $id", timeoutMs = 4000).ok) return false
            prefs.edit().putString(KEY_RETAINED_MAP, "$pkg:$id").apply()
            parkedMap?.takeIf { it.displayId != target }?.let { releaseParkedMap(it) }
            logSink?.invoke("MAP: resumed $pkg task #$id on display $target${if (display != target) " (from display $display)" else ""}")
            // A task moved over from another display (the phone) is not restarted for its bars: it may be navigating, and a
            // restart drops the route (Cadillac CT5, issue #4, 2026-12-10: Amap's guidance ended each time it came to the car)
            if (target == mapDisplayId && display != 0) reopenStuckSplash(component, target)
            return true
        }

        // The old instance goes before the new one starts: started after it, Amap's splash screen handed over to the
        // parked task, which was removed right after, and stayed black (issue #2, 2026-12-08)
        parkedMap?.takeIf { it.displayId != target }?.let {
            if (it.pkg == pkg) logSink?.invoke("MAP: parked task #${it.taskId} of $pkg could not be taken back, starting anew")
            releaseParkedMap(it)
        }
        return startNewMap(component, target)
    }

    private fun startNewMap(
        component: ComponentName,
        target: Int,
    ): Boolean {
        val pkg = component.packageName
        val result = startMapApp(component, target, forceNewTask = true, extraArgs = "--windowingMode 1")
        val ok = result.ok && result.output.contains("Starting:", ignoreCase = true)
        if (ok) {
            taskIdsOnDisplayPkg(pkg, target).firstOrNull()?.let { id ->
                appContextRef
                    ?.getSharedPreferences("settings", Context.MODE_PRIVATE)
                    ?.edit()
                    ?.putString(KEY_RETAINED_MAP, "$pkg:$id")
                    ?.apply()
            }
            if (target == mapDisplayId) {
                fixMapBars(component, target)
                reopenStuckSplash(component, target)
            }
        }
        return ok
    }

    /**
     * A map that was opened on the phone keeps its portrait window on the car's map display, with black bars beside it
     * (Amap, Pixel 9 Pro XL, issue #2, 2026-12-08). Orientation overrides and the size are fixed when Android creates the
     * activity, so its screen is created anew in the same task; the app's process is not stopped. An app with a foreground
     * service is left alone: it may be navigating, and its screen holds the route. Runs once per launch or move.
     */
    private fun fixMapBars(
        component: ComponentName,
        display: Int,
    ) {
        val pkg = component.packageName
        Bg.run("map-bars") {
            Thread.sleep(MAP_BARS_CHECK_MS)

            fun read(): LetterboxActivity? {
                if (display != mapDisplayId || activeMapComponent?.packageName != pkg) return null
                val dump = Shell.exec("dumpsys activity activities", timeoutMs = 4000).output
                return parseTopLetterboxActivity(display, dump, mapDisplayW, mapDisplayH)?.takeIf { it.packageName == pkg }
            }

            fun describe(a: LetterboxActivity) =
                "${a.inner.width}x${a.inner.height} of ${a.full.width}x${a.full.height}, reason=${a.letterboxReason}"
            val before = read()?.takeIf { hasBars(it) } ?: return@run
            // The app's own maximum aspect ratio: a new activity gets the same bars (Amap's phone app, 1325 of 1400 px on the
            // CT5), and Amap came back from the restart in portrait
            if (before.letterboxReason?.contains("ASPECT_RATIO") == true) {
                logSink?.invoke("MAP: $pkg has black bars (${describe(before)}), left as is: the app limits its own width")
                return@run
            }
            val services = Shell.exec("dumpsys activity services ${pkg.asShellArgument()}", timeoutMs = 4000)
            if (!services.ok || services.output.contains("isForeground=true")) {
                logSink?.invoke("MAP: $pkg has black bars (${describe(before)}), left as is: it may be navigating")
                return@run
            }
            if (display != mapDisplayId) return@run
            // NEW_TASK | CLEAR_TASK: new activity, same process
            val started =
                Shell.exec(
                    "am start $LAUNCHER_INTENT -n ${component.flattenToShortString().asShellArgument()} " +
                        "--display $display --windowingMode 1 -f 0x10008000",
                    timeoutMs = 8000,
                )
            logSink?.invoke("MAP: $pkg had black bars (${describe(before)}), screen created anew ok=${started.ok}")
            Thread.sleep(MAP_BARS_CHECK_MS)
            read()?.let { logSink?.invoke("MAP: $pkg now ${describe(it)}") }
        }
    }

    private const val MAP_BARS_CHECK_MS = 4_000L
    private const val SPLASH_CHECK_MS = 20_000L
    private const val SPLASH_BLACK_PERCENT = 90

    /**
     * A map still on its splash screen 20 s after it was opened, with a black picture, is started once more with a new
     * task: Amap stayed like that after a reconnect (issue #2, 2026-12-08), only a manual reopen helped.
     */
    private fun reopenStuckSplash(
        component: ComponentName,
        display: Int,
    ) {
        val pkg = component.packageName
        Bg.run("map-splash") {
            Thread.sleep(SPLASH_CHECK_MS)
            if (display != mapDisplayId || activeMapComponent?.packageName != pkg || !(dashboardMode || mapFullscreen)) return@run
            val top =
                AppWindowLog
                    .screensOf(pkg, Shell.exec("dumpsys activity activities", timeoutMs = 4000).output)
                    .firstOrNull { it.display == display } ?: return@run
            if (!top.activity.contains("Splash", ignoreCase = true)) return@run
            val black = AppWindowLog.blackPercent() ?: return@run
            if (black < SPLASH_BLACK_PERCENT) return@run
            val started =
                Shell.exec(
                    "am start $LAUNCHER_INTENT -n ${component.flattenToShortString().asShellArgument()} " +
                        "--display $display --windowingMode 1 -f 0x10008000",
                    timeoutMs = 8000,
                )
            logSink?.invoke("MAP: $pkg still on ${top.activity} after ${SPLASH_CHECK_MS / 1000}s, $black% black, reopened ok=${started.ok}")
        }
    }

    /** A map left by a switch closes after this long unused (user request 2026-12-09). */
    private const val LEFT_MAP_CLOSE_MS = 10 * 60_000L

    /** Package -> when it stopped being the active map. */
    private val leftMaps = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Closes [pkg]'s car tasks [LEFT_MAP_CLOSE_MS] after another map took its place, unless it came back meanwhile. Only
     * the task is removed, as from recents: no force-stop.
     */
    private fun closeLeftMapLater(pkg: String) {
        val own = appContextRef?.packageName
        if (pkg == own) return
        val left = android.os.SystemClock.elapsedRealtime()
        leftMaps[pkg] = left
        val display = mapDisplayId
        Bg.run("left-map") {
            Thread.sleep(LEFT_MAP_CLOSE_MS)
            if (leftMaps[pkg] != left || activeMapComponent?.packageName == pkg || display != mapDisplayId) return@run
            leftMaps.remove(pkg)
            val ids = listOf(mapDisplayId, appDisplayId, appHiDisplayId).filter { it >= 0 }.flatMap { taskIdsOnDisplayPkg(pkg, it) }
            val closed = ids.count { removeTask(it) }
            if (ids.isNotEmpty()) {
                logSink?.invoke(
                    "MAP: closed $pkg, unused for ${LEFT_MAP_CLOSE_MS / 60_000} min after a map switch ($closed/${ids.size} tasks)",
                )
            }
        }
    }

    /**
     * Opens [service]'s car UI in DroidCar's [io.github.ezn24.droidcar.carapp.CarAppMapActivity] on the map display.
     * The activity is singleTask in its own affinity, so a second launch reuses it and switches the hosted app.
     */
    private fun openCarAppMap(
        context: Context,
        service: ComponentName,
        target: Int,
    ): Boolean {
        val activity =
            io.github.ezn24.droidcar.carapp.CarAppMapActivity
                .component(context)
        val result =
            Shell.exec(
                "am start -n ${activity.flattenToShortString().asShellArgument()} " +
                    "--es ${io.github.ezn24.droidcar.carapp.CarAppMapActivity.EXTRA_SERVICE} " +
                    "${service.flattenToShortString().asShellArgument()} --display $target --windowingMode 1",
                timeoutMs = 8000,
            )
        val ok = result.ok && (result.output.contains("Starting:", ignoreCase = true) || result.output.contains("brought to the front"))
        logSink?.invoke("MAP: car UI of ${service.packageName} on display $target ok=$ok")
        return ok
    }

    private fun startMapApp(
        component: ComponentName,
        displayId: Int,
        forceNewTask: Boolean,
        extraArgs: String = "",
    ): Shell.Result {
        // Ignoring the orientation request on the map only triggers the system's portrait letterbox bars; finish the session landscape
        // override before launching.
        if (displayId == mapDisplayId) appContextRef?.let { AppOrientationCompat.prepareMap(it, component.packageName) }
        val suffix =
            (if (forceNewTask) " -f 0x18000000" else "") +
                (if (extraArgs.isEmpty()) "" else " $extraArgs")
        var last: Shell.Result? = null
        for (target in mapLaunchCandidates(component)) {
            val result =
                Shell.exec(
                    "am start $LAUNCHER_INTENT -n ${target.asShellArgument()} --display $displayId$suffix",
                    timeoutMs = 8000,
                )
            val ok = result.ok && result.output.contains("Starting:", ignoreCase = true)
            if (ok) return result
            logSink?.invoke(
                "LAUNCH(${component.packageName}): entry $target failed to launch (${result.output.take(80)}) - trying the next candidate",
            )
            last = result
        }
        return last
            ?: Shell.exec(
                "am start $LAUNCHER_INTENT -n ${component.flattenToShortString().asShellArgument()} --display $displayId$suffix",
                timeoutMs = 8000,
            )
    }

    /**
     * One `dumpsys activity activities` is parsed into "displayId -> package -> task ID list".
     * Previously the three query functions each dumped separately (one launchApp ran up to 3 dumps, each a shell command
     * with a 4s timeout) - now they all reuse a snapshot taken here.
     */

    /** Car-owned tasks are cleaned up across sessions. The active map is tracked separately for handoff. */
    private const val KEY_CAR_TASKS = "carTaskIds"
    private const val KEY_RETAINED_MAP = "retainedVehicleMapTask"
    private const val PARKED_MAP_TTL_MS = 30 * 60_000L

    private fun retainedMapId(entry: String?): String? = entry?.substringAfter(':', "")?.takeIf { it.toIntOrNull() != null }

    private fun rememberCarTasks(
        snapshot: Map<Int, Map<String, List<String>>>,
        displays: Collection<Int>,
        ctx: Context? = appContextRef,
    ) {
        if (ctx == null) return
        val own = ctx.packageName
        val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val retained = retainedMapId(prefs.getString(KEY_RETAINED_MAP, null))
        val ids =
            displays
                .flatMap { id ->
                    snapshot[id]
                        .orEmpty()
                        .filterKeys { it != own }
                        .values
                        .flatten()
                }.filter { it.all(Char::isDigit) }
        val remembered = prefs.getStringSet(KEY_CAR_TASKS, emptySet()).orEmpty()
        val merged = (remembered + ids).filterNot { it == retained }.toSet()
        if (merged != remembered) prefs.edit().putStringSet(KEY_CAR_TASKS, merged).apply()
    }

    /**
     * Remove the head-unit tasks left over from the previous session (background thread). Tasks being used on the head-unit displays in
     * the current session are all kept -
     * the new session may already have opened apps and recorded them in the same list.
     */
    private fun purgeRememberedTasks(ctx: Context) {
        val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val remembered = prefs.getStringSet(KEY_CAR_TASKS, emptySet()).orEmpty()
        if (remembered.isEmpty()) return
        val live = (listOf(appDisplayId, appHiDisplayId, mapDisplayId, mediaDisplayId) + preservedDisplayIds()).filter { it >= 0 }
        val snapshot = if (live.isEmpty()) emptyMap() else taskIdsByDisplayPkg()
        val keep = live.flatMap { id -> snapshot[id].orEmpty().values.flatten() }.toSet()
        val retained = retainedMapId(prefs.getString(KEY_RETAINED_MAP, null))
        val ids = (remembered - keep).filterNot { it == retained }
        if (ids.isEmpty()) return
        val removed =
            runCatching {
                CarInputClient.service?.removeTasks(ids.mapNotNull { it.toIntOrNull() }.toIntArray())
            }.getOrNull()
        prefs.edit().putStringSet(KEY_CAR_TASKS, remembered - ids.toSet()).apply()
        logSink?.invoke(
            "LAUNCHER: cleaned up ${ids.size} leftover head-unit tasks of the last session " +
                "(removeTask ok ${removed ?: "service unavailable"})",
        )
    }

    /**
     * Remove a task completely: prefer the UserService's removeTask (also deletes the phone's "recents" record),
     * and when unavailable fall back to `am stack remove` (deletes only the task, leaving a card in recents). Called on a background
     * thread.
     */
    fun removeTask(taskId: String): Boolean {
        val id = taskId.toIntOrNull() ?: return false
        val viaService = runCatching { CarInputClient.service?.removeTasks(intArrayOf(id)) }.getOrNull()
        if (viaService == 1) return true
        return Shell.exec("am stack remove $id", timeoutMs = 4000).ok
    }

    private val mapWatchGeneration =
        java.util.concurrent.atomic
            .AtomicInteger()

    /**
     * Brings the session's map back when its task disappears from the map display: swiping it away in the phone's recents
     * (the car's map task is listed there) left the map card / full-screen map black until a reconnect (user report
     * 2026-12-06). Two misses in a row (12 s) relaunch it on the same display; a deliberate map switch keeps the task.
     */
    private fun startMapWatch() {
        val generation = mapWatchGeneration.incrementAndGet()
        Thread({
            var misses = 0
            while (mapWatchGeneration.get() == generation) {
                try {
                    Thread.sleep(MAP_WATCH_MS)
                } catch (_: InterruptedException) {
                    return@Thread
                }
                if (mapWatchGeneration.get() != generation) return@Thread
                val map = activeMapComponent ?: continue
                val display = mapDisplayId
                if (display < 0 || parkedMap != null) continue
                // Any task on the map display counts (only the map ever lives there): a car UI is our own activity, checked
                // in process; otherwise one ActivityTaskManager binder call, and the full task dump (100s of KB every 6 s
                // for the whole drive) only where that hidden API is missing. The dump is keyed by task affinity, not
                // package: matching packages reopened Waze's car UI every 12 s (2026-12-06).
                val present =
                    if (io.github.ezn24.droidcar.carapp.CarAppMapActivity
                            .isShowingOn(display)
                    ) {
                        true
                    } else {
                        val count =
                            runCatching { CarInputClient.service?.taskCountOnDisplay(display) }.getOrNull() ?: -1
                        if (count >= 0) {
                            count > 0
                        } else {
                            val snapshot = readTaskSnapshot() ?: continue
                            snapshot[display].orEmpty().values.any { it.isNotEmpty() }
                        }
                    }
                misses = if (present) 0 else misses + 1
                if (misses >= 2 && mapWatchGeneration.get() == generation) {
                    misses = 0
                    logSink?.invoke("MAP: ${map.packageName} is gone from the map display (closed from recents?), reopening it")
                    switchMap(map)
                }
            }
        }, "map-watch").apply {
            isDaemon = true
            start()
        }
    }

    private const val MAP_WATCH_MS = 6_000L

    private fun android.app.Activity?.isAlive(): Boolean = this != null && !isFinishing && !isDestroyed

    /**
     * The dock or the desktop was destroyed for good (not a configuration change) while the car screen is up: start it
     * again on its display. "Close all" in the S24's recents removed both although every car activity is
     * `excludeFromRecents` (2026-12-07: the map came back through the map watch, the dock stayed empty). Event driven, so
     * the car shows the gap for well under a second and nothing polls; a detach or rebuild in between (new watch
     * generation) cancels it.
     */
    fun onCarActivityDestroyed(dock: Boolean) {
        if (lastAttach == null) return
        val generation = mapWatchGeneration.get()
        val pkg = appContextRef?.packageName ?: return
        Bg.run("car-activity-reopen") {
            Thread.sleep(CAR_ACTIVITY_REOPEN_MS)
            if (lastAttach == null || mapWatchGeneration.get() != generation) return@run
            val alive = if (dock) DockActivity.current.isAlive() else GridActivity.current.isAlive()
            val display = if (dock) dockDisplayId else gridDisplayId
            if (alive || display < 0) return@run
            val cls = if (dock) DockActivity::class.java.name else GridActivity::class.java.name
            val ok = startOn(display, "$pkg/$cls")
            logSink?.invoke("LAUNCHER: the ${if (dock) "dock" else "desktop"} was closed (from recents?), reopened ok=$ok")
        }
    }

    private const val CAR_ACTIVITY_REOPEN_MS = 300L

    private fun taskIdsByDisplayPkg(): Map<Int, Map<String, List<String>>> = readTaskSnapshot().orEmpty()

    private fun readTaskSnapshot(): Map<Int, Map<String, List<String>>>? {
        val result = Shell.exec("dumpsys -t 3 activity activities", timeoutMs = 4000)
        if (!result.ok || !result.output.contains("Display")) return null
        return parseTaskDisplays(result.output).takeIf { it.isNotEmpty() }
    }

    /** Background management only views head-unit tasks; a read failure throws and must not be disguised as an empty list. */
    fun vehicleAppTasks(): Map<String, List<String>> = vehicleTasksOf(readAllTaskDisplays())

    private fun readAllTaskDisplays(): Map<Int, Map<String, List<String>>> {
        val result = Shell.exec("dumpsys activity activities", timeoutMs = 4000)
        check(result.ok && result.output.contains("Display")) {
            logSink?.invoke("RECENTS: head-unit task query failed exit=${result.exitCode}")
            "Unable to read vehicle tasks"
        }
        return parseTaskDisplays(result.output)
    }

    private fun vehicleTasksOf(displays: Map<Int, Map<String, List<String>>>): Map<String, List<String>> =
        vehicleTasks(
            displays,
            setOf(appDisplayId, appHiDisplayId, mapDisplayId, mediaDisplayId),
            appContextRef?.packageName.orEmpty(),
        )

    /**
     * Re-fetch the real tasks and then remove the given head-unit windows, without force-stopping the phone process. Called in the
     * background.
     */
    fun closeVehicleApps(packages: Set<String>): Boolean {
        val requested = packages.intersect(sessionApps().map { it.packageName }.toSet())
        if (requested.isEmpty()) return true
        // One task dump serves both the media-pane check and the first removal round (it was two back-to-back dumps)
        val displays = readAllTaskDisplays()
        val mediaPackages = displays[mediaDisplayId]?.keys.orEmpty()
        // A re-check right after removal would give false alarms: task removal lags, and navigation / music / chat apps may rebuild the
        // task right after being removed.
        // At most three rounds of "remove -> staged wait and re-check"; only those still present count as failures, and the package and
        // task id are written to the log.
        var after = vehicleTasksOf(displays)
        for (round in 1..CLOSE_ROUNDS) {
            val ids = requested.flatMap { after[it].orEmpty() }.distinct()
            if (ids.isEmpty()) break
            ids.forEach { id ->
                check(id.all(Char::isDigit))
                removeTask(id)
            }
            val deadline = SystemClock.uptimeMillis() + CLOSE_VERIFY_MS
            do {
                Thread.sleep(CLOSE_POLL_MS)
                after = vehicleAppTasks()
            } while (requested.any { it in after } && SystemClock.uptimeMillis() < deadline)
            if (requested.none { it in after }) break
            logSink?.invoke(
                "RECENTS: still present after round $round of closing: " +
                    requested.filter { it in after }.joinToString { "$it${after[it]}" },
            )
        }
        val closed = requested.filter { it !in after }.toSet()
        synchronized(runningApps) { runningApps.removeAll { it.packageName in closed } }
        if (activeMapComponent?.packageName in closed) activeMapComponent = null
        if (activeMediaComponent?.packageName in closed) activeMediaComponent = null
        if (closed.any { it in mediaPackages }) closeMediaPane()
        notifyRunningAppsChanged()
        return requested.none { it in after }
    }

    /** [origin]: the button that opened it (stream coordinates); background apps grow out of it like an app does. */
    fun showRecentApps(
        context: Context,
        origin: android.graphics.RectF? = null,
    ) {
        val display = gridDisplayId.takeIf { it >= 0 } ?: return
        dashboardUserDragging = false
        dashboardPageAnimating = false
        dashboardMode = false
        mapFullscreen = false
        refreshDockSolid()
        notifyDashboard()
        composer?.setTileLayout(DualDisplayComposer.TileLayout.HIDDEN)
        composer?.requestActiveApp(display == appHiDisplayId)
        appAreaDisplay = display
        val options =
            android.app.ActivityOptions
                .makeBasic()
                .apply { launchDisplayId = display }
        context.startActivity(
            android.content.Intent(context, RecentAppsActivity::class.java).apply {
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                origin?.let { putExtra(RecentAppsActivity.EXTRA_ORIGIN, floatArrayOf(it.left, it.top, it.right, it.bottom)) }
            },
            options.toBundle(),
        )
    }

    private fun tasksOf(
        snapshot: Map<Int, Map<String, List<String>>>,
        pkg: String,
        displayId: Int,
    ): List<String> = snapshot[displayId]?.get(pkg).orEmpty()

    /**
     * Ensure the default map is on the map display: am start on an existing task = bring it to the foreground (state kept, navigation
     * uninterrupted),
     * no task = fresh launch. Called on a background thread.
     */
    @Synchronized
    private fun ensureMapTask() {
        if (mapDisplayId < 0) {
            // Diagnostics (2026-10-18 "map card does not render after reinstall"): this used to return silently, making it impossible to
            // tell
            // "map display not created" from "map display created but app not launched"
            logSink?.invoke("LAUNCHER: map display not created (mapDisplayId=-1) - skipping default map launch")
            return
        }
        val ctx =
            appContextRef ?: run {
                logSink?.invoke("LAUNCHER: appContext not ready - skipping default map launch")
                return
            }
        val component =
            activeMapComponent?.takeIf { ctx.packageManager.getLaunchIntentForPackage(it.packageName) != null }
                ?: defaultMapComponent(ctx) ?: run {
                logSink?.invoke("LAUNCHER: no map app found (within the whitelist) - map tile empty")
                return
            }
        // Without MULTIPLE_TASK: when the task is already on the map display this is equivalent to bringing it to the foreground
        val target = mapDisplayId
        if (activeMapComponent != component || taskIdsOnDisplayPkg(component.packageName, target).isEmpty()) {
            switchMap(component)
        }
    }

    /**
     * Launch / switch an app.
     * The target display is routed by the per-app supersampling preference (SupersamplePrefs):
     * - supersampling on (or auto-detected as a portrait app) -> supersampled display (1551x810 scaled back, the fixed-pixel top band
     * takes a small share)
     *  - supersampling off (landscape / map apps) -> native display (1:1 rendering, sharper, GPU cost 1/2.25)
     *
     * Behavior measured on this ROM (MagicOS): `am start --display X` on an existing task only "brings it to the foreground"
     * and does not land it on display X; `am task move` silently does nothing; `am task remove` does not exist, and tasks are cleared with
     * `am stack remove <taskId>` (RootTask id == taskId in this version). The reliable approach:
     *  1) the target display already has a task of the package -> plain launch brings it forward (reuse, keeping the task stack)
     * 2) the target display has none -> first clear the package's task on the **other app display** (to avoid dual instances after a
     * preference switch),
     *     then create a new instance on the target display with `-f 0x18000000` (NEW_TASK|MULTIPLE_TASK)
     *
     * Known limitation (measured 2026-10-10): when the app also has an instance on the phone side, the process baseline density stays at
     * the phone display (560dpi) and text on the head-unit display renders too large (~2.2x). The only real fix is force-restarting that
     * process,
     * but it would kill the instance the user is using on the phone (unacceptable) - so it is left as is.
     */
    fun launchApp(component: ComponentName): Boolean {
        if (appDisplayId < 0) return false
        // The "force landscape" override at session setup is written asynchronously, and am compat kills the target app immediately:
        // the queue must drain before launching, otherwise the app is killed by the override write right after it starts (seen as a crash
        // / falling back to the phone display).
        // The executor is single-thread FIFO, so normally the override was written long ago and this returns immediately.
        AppOrientationCompat.awaitPending()
        // Map app -> map display fullscreen (the task stays on the map display; tapping from the desktop grid also goes to the map display,
        // sharing the same task with the dashboard, so navigation state is not lost)
        if (isMapPackage(component.packageName) && mapDisplayId >= 0) {
            return launchMapOnMapDisplay(component)
        }
        val ctx = appContextRef
        val requestedHi =
            ctx != null &&
                appHiDisplayId >= 0 &&
                SupersamplePrefs.shouldSupersample(ctx, component)
        // The local IME sees display bounds, not the app's padding. If resizing fails, use the
        // native app area instead of hiding the keyboard edge behind either side of the Dock.
        val needsAppBounds = component.className != GridActivity::class.java.name
        if (requestedHi && needsAppBounds) setHiWide(false)
        val wantHi = requestedHi && (!needsAppBounds || !hiFullWidth)
        val targetDisplay = if (wantHi) appHiDisplayId else appDisplayId
        val firstLatchingLaunch =
            wantHi && component.packageName in LAYOUT_LATCHING_PACKAGES && layoutLatchedPackages.add(component.packageName)
        // Chat mode: before a chat app launches, set the target display to tablet density (it starts directly in two-pane, without
        // flashing the phone version once); restore for other apps
        if (ctx != null) ChatMode.beforeLaunch(ctx, targetDisplay, component.packageName) { logSink?.invoke(it) }
        // Task queries share one dumpsys snapshot (previously onTarget + cleaning two displays ran up to 3 commands with 4s timeouts back
        // to back)
        val tasks = taskIdsByDisplayPkg()
        rememberCarTasks(tasks, listOf(appDisplayId, appHiDisplayId, mapDisplayId, mediaDisplayId).filter { it >= 0 })
        // A singleTask media entry reuses the task on the media display, and switching to the ordinary app display would only show blank.
        // Stay in the media area as the user set, and bring the dashboard to the foreground.
        val onMedia = mediaDisplayId >= 0 && tasksOf(tasks, component.packageName, mediaDisplayId).isNotEmpty()
        if (onMedia && ctx != null && isMusicApp(ctx, component.packageName)) {
            showDashboard()
            return launchMediaApp(component)
        }
        if (onMedia) {
            // A non-music app wrongly entered the media display: move it away and open it on the app display as usual, so it is no longer
            // brought back to the media area every time
            tasksOf(tasks, component.packageName, mediaDisplayId).forEach { taskId ->
                if (taskId.all(Char::isDigit)) removeTask(taskId)
            }
            if (activeMediaComponent?.packageName == component.packageName) {
                activeMediaComponent = null
                closeMediaPane()
            }
            logSink?.invoke("MEDIA: ${component.packageName} is not a music app, moving it from the media area back to the app display")
        }
        val onTarget = tasksOf(tasks, component.packageName, targetDisplay).isNotEmpty()
        if (!onTarget && !isMapPackage(component.packageName)) {
            // After a preference switch clean up the old task on the other app display (dual instances on different displays each keep
            // their own state and are confusing)
            val otherDisplay = if (targetDisplay == appHiDisplayId) appDisplayId else appHiDisplayId
            if (otherDisplay >= 0) {
                tasksOf(tasks, component.packageName, otherDisplay).forEach { taskId ->
                    removeTask(taskId)
                    Log.i(TAG, "cleaning old-display task pkg=${component.packageName} task=$taskId display=$otherDisplay")
                }
            }
        }
        val staged = !onTarget && firstLatchingLaunch && stageOnAppDisplay(component)
        var ok: Boolean
        val result: Shell.Result
        if (isMapPackage(component.packageName)) {
            ok = openMapTask(component, targetDisplay)
            if (ok) activeMapComponent = component
            result = Shell.Result(if (ok) 0 else -1, "map task")
        } else {
            val target = component.flattenToShortString()
            result =
                if (onTarget || staged) {
                    Shell.exec("am start $LAUNCHER_INTENT -n ${target.asShellArgument()} --display $targetDisplay", timeoutMs = 8000)
                } else {
                    // MULTIPLE_TASK: even if the app has a task on another display, force a new instance on the target display
                    Shell.exec(
                        "am start $LAUNCHER_INTENT -n ${target.asShellArgument()} --display $targetDisplay -f 0x18000000",
                        timeoutMs = 8000,
                    )
                }
            ok = result.ok && result.output.contains("Starting:", ignoreCase = true)
            if (!ok && (onTarget || staged)) {
                // The reuse path failed (the task may have been moved away by the system): fall back to a fresh MULTIPLE_TASK launch
                val retry =
                    Shell.exec(
                        "am start $LAUNCHER_INTENT -n ${target.asShellArgument()} --display $targetDisplay -f 0x18000000",
                        timeoutMs = 8000,
                    )
                ok = retry.ok && retry.output.contains("Starting:", ignoreCase = true)
            }
        }
        logSink?.invoke(
            "LAUNCH(${component.packageName}): hi=$wantHi disp=$targetDisplay onTarget=$onTarget ok=$ok " +
                "out=${result.output.take(80)}",
        )
        if (ok) {
            if (!onTarget && !staged) bringFromPhone(component.packageName, targetDisplay)
            recordSessionApp(component, targetDisplay)
            AppWindowLog.schedule(component.packageName, targetDisplay) {
                // Not desktopInFront: on its own display the desktop can stay resumed while an app is shown on the other
                !dashboardMode && !mapFullscreen && activeAppDisplayId() == targetDisplay
            }
            // Opening an ordinary app in dashboard / fullscreen map: leave the dashboard and hide the map layer,
            // otherwise the SPLIT band keeps drawing over the app (measured: the map tile covered the opened app)
            dashboardPageAnimating = false
            dashboardUserDragging = false
            if (dashboardMode || mapFullscreen) {
                dashboardMode = false
                mapFullscreen = false
                refreshDockSolid()
                notifyDashboard()
                logSink?.invoke("LAUNCHER: leaving dashboard (an ordinary app was opened)")
            }
            composer?.setTileLayout(DualDisplayComposer.TileLayout.HIDDEN)
            // The compositor switches to the target display (supersampled display waits for its first frame; native display switches
            // instantly)
            val origin = takeLaunchOrigin(component.packageName)
            composer?.prepareTransition(
                DualDisplayComposer.TransitionSpec(opening = true, rect = origin, iconRadius = iconRadiusOf(origin)),
            )
            composer?.requestActiveApp(targetDisplay == appHiDisplayId)
            appAreaDisplay = targetDisplay
            frontPackage = component.packageName
            refreshDockSolid()
            composer?.animateAppEntry()
            // When the app is already running and was brought forward by the system with its old configuration: probe once after launch
            // whether it is still
            // letterboxed (the hint card only applies to apps on the "app landscape" list; other apps do not count)
            val ctx = appContextRef
            if (ctx != null) {
                LetterboxHintController.scheduleProbe(ctx, "app launch", displayIdHint = targetDisplay, pkg = component.packageName)
            }
        } else {
            Log.w(TAG, "launch failed: ${result.output.take(120)}")
        }
        return ok
    }

    // ICU Han-character -> pinyin transliteration (built into Android, no third-party pinyin library needed).
    // "Han-Latin" output carries tones; append Latin-ASCII to strip them (gao with tone -> gao).
    // Transliterator is not thread-safe, so all access takes a lock.
    private val hanLatinLock = Any()
    private val hanLatin by lazy {
        android.icu.text.Transliterator
            .getInstance("Han-Latin; Latin-ASCII")
    }

    private fun toLatin(text: String): String =
        synchronized(hanLatinLock) {
            runCatching { hanLatin.transliterate(text) }.getOrDefault(text)
        }

    /**
     * Sort key: full name to lowercase pinyin, keeping only letters and digits (digits < letters, so the # group naturally comes first).
     */
    private fun pinyinKey(label: String): String = toLatin(label).lowercase().filter { it.isLetterOrDigit() }

    @Volatile
    private var appsCache: List<AppEntry>? = null

    /** App list cache (shared by the desktop and head-unit settings; invalidated on install/uninstall broadcasts). */
    private val appsScanLock = Any()

    fun cachedApps(context: Context): List<AppEntry> {
        appsCache?.let { return it }
        check(android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) { "Cold app scan must run off the main thread" }
        return synchronized(appsScanLock) {
            appsCache ?: scanLaunchableApps(context.applicationContext).also { appsCache = it }
        }
    }

    /**
     * Reads only the shared cache and **never scans**: screens that must fetch the list on the main thread (settings pages etc.) use this,
     * and on a cache miss they scan asynchronously themselves (the synchronous fallback of cachedApps would put a whole-page app scan on
     * the UI thread).
     */
    fun peekCachedApps(): List<AppEntry>? = appsCache

    /** Feeds a result scanned by an external thread into the shared cache (so the settings page opens instantly after the desktop scan). */
    fun adoptAppsCache(apps: List<AppEntry>) {
        if (appsCache == null) appsCache = apps
    }

    /** Bumped by every invalidation: a delayed re-warm only runs if no newer change came in meanwhile (debounces app-update bursts). */
    @Volatile
    private var appsCacheGeneration = 0

    /**
     * Scans the app list in the background ahead of time, so the desktop does not show its spinner after connecting (the cold scan
     * used to start only when the desktop was first drawn). Called when a connection starts; a no-op when the cache is warm.
     */
    fun warmAppsCache(
        context: Context,
        delayMillis: Long = 0L,
    ) {
        if (appsCache != null) return
        val app = context.applicationContext
        val generation = appsCacheGeneration
        Bg.run("apps-warm") {
            if (delayMillis > 0) Thread.sleep(delayMillis)
            if (generation != appsCacheGeneration || appsCache != null) return@run
            runCatching { cachedApps(app) }
        }
    }

    /** A package was installed, removed or updated: drop the list, and rescan right away while a car is connected. */
    fun invalidateAppsCache(context: Context? = null) {
        appsCache = null
        appsCacheGeneration++
        if (context != null && appContext() != null) warmAppsCache(context, delayMillis = 3_000L)
    }

    fun launchableApps(context: Context): List<AppEntry> = cachedApps(context)

    /**
     * Scans all launchable apps (shared by the desktop grid and the settings page).
     *
     * Three places must be fault-tolerant (rechecked after the 2026-10-23 user report "some apps were not scanned"):
     *  1. **No more `take(200)`**: the old implementation put the cap **before** `sortedBy`, taking the first 200 in the
     *     order returned by `queryIntentActivities` - with many apps installed the later ones were simply lost,
     *     and which ones depended on the system's return order (looking like "a few random misses"). All are kept now.
     *  2. **try/catch per app**: `loadLabel`/`loadIcon` throw `Resources.NotFoundException` etc. for APKs with broken resources; the old
     *     implementation was a Sequence chain, and one bad app made
     *     `toList()` throw as a whole -> the desktop showed **no apps at all**. Now a single failure is skipped and counted.
     *  3. **Same-package dedup**: one package can have several launcher activities (measured on K40: 83
     *     activities map to only 82 packages, com.android.contacts has 4), and the old implementation displayed duplicates.
     *
     * Apps that still cannot be found belong to Android package visibility / multi-user layers, outside this function's control:
     *  - work profile, app clones / dual apps run under another userId,
     *    and `queryIntentActivities` returns only the current user's;
     *  - the ROM's "hide apps" feature makes apps invisible to this process;
     *  - apps with only a LEANBACK / custom category entry do not fall under LAUNCHER semantics.
     */
    private fun scanLaunchableApps(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val intent =
            android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
                addCategory(android.content.Intent.CATEGORY_LAUNCHER)
            }
        val resolved =
            try {
                pm.queryIntentActivities(intent, 0)
            } catch (error: Throwable) {
                logSink?.invoke("LAUNCHER: app scan failed - ${error.message} (the desktop will be empty)")
                return emptyList()
            }
        var skipped = 0
        val infos = resolved.mapNotNull { it.activityInfo }
        // Same-package multi-entry dedup (strategy in dedupeLauncherPackages, unit-tested): keep the first entry of each package
        val keepOrder = dedupeLauncherPackages(infos.map { it.packageName }, context.packageName)
        val firstInfoByPackage = LinkedHashMap<String, android.content.pm.ActivityInfo>(keepOrder.size)
        infos.forEach { info -> firstInfoByPackage.putIfAbsent(info.packageName, info) }
        // Pinyin key computed once per app (previously repeated transliteration per pair inside the comparator, 150 apps ~ thousands of
        // ICU calls)
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val diskCache = AppScanCache(context)
        val skippedCount =
            java.util.concurrent.atomic
                .AtomicInteger()
        // Label + icon loading dominates the scan (457 apps took ~12 s on one thread on the S24, 2026-11-24), and the desktop and
        // dashboard waited for it: load them on a small pool, keeping the system order
        val pool =
            java.util.concurrent.Executors
                .newFixedThreadPool(SCAN_THREADS)
        val loaded =
            try {
                pool
                    .invokeAll(
                        keepOrder.mapNotNull { firstInfoByPackage[it] }.map { info ->
                            java.util.concurrent.Callable { loadAppEntry(context, pm, info, skippedCount, diskCache) }
                        },
                    ).map { it.get() }
            } finally {
                pool.shutdown()
            }
        val apps = loaded.filterNotNull()
        skipped = skippedCount.get()
        logSink?.invoke(
            "LAUNCHER: app scan ${apps.size} apps in ${android.os.SystemClock.elapsedRealtime() - startedAt} ms " +
                "($SCAN_THREADS threads, ${diskCache.reused} from the disk cache)",
        )
        Bg.run("app-scan-save") { diskCache.save() }
        if (skipped > 0 || resolved.size != apps.size) {
            // Diagnostic trace: when users report "missing apps", this single line is enough to tell
            // "the system only returned this many / same-package entries were merged" from "label/icon loading failed and was skipped"
            logSink?.invoke(
                "LAUNCHER: app scan system returned ${resolved.size} activities -> ${apps.size} apps" +
                    if (skipped > 0) " (skipped $skipped: label/icon load failed)" else " (same-package entries merged)",
            )
        }
        return apps.sortedBy { it.second }.map { it.first }
    }

    private const val SCAN_THREADS = 4

    private fun loadAppEntry(
        context: Context,
        pm: android.content.pm.PackageManager,
        info: android.content.pm.ActivityInfo,
        skipped: java.util.concurrent.atomic.AtomicInteger,
        diskCache: AppScanCache,
    ): Pair<AppEntry, String>? =
        // A single app's loadLabel/loadIcon throwing must not bring down the whole list
        runCatching {
            val component = ComponentName(info.packageName, info.name)
            diskCache.lookup(info)?.let { hit ->
                return@runCatching AppEntry(
                    component,
                    hit.label,
                    android.graphics.drawable.BitmapDrawable(context.resources, hit.icon),
                ) to hit.key
            }
            val label = info.loadLabel(pm).toString().ifBlank { info.packageName }
            // Do not cache the oversized raw icon of each APK, to avoid hundreds of adaptive icons blowing up memory.
            val icon = AppIcons.rounded(info.loadIcon(pm), 144, cache = false)
            val key = pinyinKey(label)
            diskCache.put(info, label, key, icon)
            AppEntry(
                component = component,
                label = label,
                icon = android.graphics.drawable.BitmapDrawable(context.resources, icon),
            ) to key
        }.onFailure {
            skipped.incrementAndGet()
        }.getOrNull()

    /** Letter index group key: digit -> "#", ASCII letter -> uppercase letter, Han character -> pinyin initial. */
    fun indexLetterOf(label: String): String {
        val first = label.firstOrNull() ?: return "#"
        return when {
            first.isDigit() -> "#"
            first.isLetter() && first.code < 128 -> first.uppercaseChar().toString()
            else -> {
                val latin = toLatin(first.toString()).lowercase()
                latin.firstOrNull { it in 'a'..'z' }?.uppercaseChar()?.toString() ?: "#"
            }
        }
    }

    // ---- Shizuku self-healing ----

    @Volatile
    private var watchdogActive = false
    private var watchdogThread: Thread? = null

    val taskRegex = Regex("""Task\{[0-9a-f]+ #(\d+) type=standard A=\d+:(\S+)""")

    /** Diagnostics log outlet (wired to the file log by MainActivity). */
    @Volatile
    var logSink: ((String) -> Unit)? = null

    /** Application context (needed by Shizuku self-healing). */
    @Volatile
    private var appContextRef: android.content.Context? = null

    /**
     * Shizuku touch-injection self-healing: when the service disconnects, try to unfreeze and rebind (once every 4s; when healthy
     * the service is non-null and it is skipped at zero cost). Fixes the "must force-stop the app and reopen it" problem.
     *
     * Note: the former "task guard" (pulling an app back after it escaped to the main screen) was removed after real-device verification
     * on 2026-10-10:
     * under a trusted virtual display in-app jumps naturally stay on the head-unit display, opening on the phone side naturally follows to
     * the phone,
     * and reopening from the head-unit dock returns to the head-unit side - no pull-back intervention is needed any more.
     */
    private fun startShizukuHealer() {
        if (watchdogActive) return
        watchdogActive = true
        watchdogThread =
            Thread({
                while (watchdogActive && appDisplayId >= 0) {
                    try {
                        val ctx = appContextRef
                        if (ctx != null && CarInputClient.service == null) {
                            runCatching {
                                Shell.exec("am unfreeze moe.shizuku.privileged.api", timeoutMs = 2500)
                            }
                            CarInputClient
                                .ensure(ctx)
                        }
                    } catch (_: Exception) {
                    }
                    try {
                        Thread.sleep(4000)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }, "shizuku-healer").apply {
                isDaemon = true
                start()
            }
    }

    /**
     * Make the app display **ignore the orientation requested by apps** (keeping the landscape/portrait form the virtual display was
     * created with).
     *
     * The command accepts only true/1/false/0 - passing `reset` prints
     * `Error: expecting true, 1, false, 0, but we get reset` and **writes only to stderr**,
     * while `Shell.exec` does not read stderr, so it silently had no effect (this method's predecessor was written that way:
     * the orientation policy never took effect, and Toutiao rotated the whole AppHi display to portrait). Hence read-back verification is
     * required after writing.
     */

    /** Density the app display was created with this session (the automatic app size). */
    @Volatile
    private var appAutoDensity = 0

    /**
     * The user changed the app size of this car (Display page): the app display gets its new density now; apps on it
     * redraw with their new layout.
     */
    fun onAppSizeChanged() {
        val displays = listOf(appDisplayId, appHiDisplayId).filter { it >= 0 }.distinct()
        if (displays.isNotEmpty()) Bg.run("app-density") { displays.forEach(::applyAppDensity) }
    }

    /**
     * Ordinary apps on a wide, low car screen see a tablet (issue #3: 1280x480 left about 1050 x 430 dp, Spotify drew its
     * tablet layout). A larger size per car makes them look like a phone in landscape. Set or reset on every connection:
     * a `wm density` override stays with the display's unique id. Pixels and touch are unchanged.
     */
    internal fun applyAppDensity(display: Int) {
        if (ChatMode.overrides(display)) return
        val auto =
            when (display) {
                appDisplayId -> appAutoDensity
                appHiDisplayId -> hiDensityDpi
                else -> return
            }
        if (display < 0 || auto <= 0) return
        val scale =
            appContextRef?.let {
                io.github.ezn24.droidcar.cars.KnownCars
                    .appScale(it)
            }
        val want = AppDensityScale.desiredDensity(auto, scale)

        fun current() =
            Regex("""Override density: (\d+)""")
                .find(Shell.exec("wm density -d $display", timeoutMs = 3000).output)
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull()
        if (current() == want) return
        if (want == null) {
            Shell.exec("wm density reset -d $display", timeoutMs = 3000)
        } else {
            Shell.exec("wm density $want -d $display", timeoutMs = 3000)
        }
        val after = current()
        logSink?.invoke(
            "LAUNCHER: app display density -> ${after ?: "automatic $auto"}dpi" +
                (scale?.let { " (app size ${(it * 100).toInt()}%)" } ?: "") +
                if (after != want) " (not applied)" else "",
        )
    }

    private fun applyIgnoreOrientationRequest(vararg ids: Int) {
        val targets = ids.filter { it >= 0 }
        if (targets.isEmpty()) return
        val failed = targets.filter { id -> !setIgnoreOrientationRequest(id, true) }
        if (failed.isEmpty()) {
            logSink?.invoke(
                "LAUNCHER: app displays ignore orientation requests ${targets.joinToString("/")} (guards against rotation)",
            )
        } else {
            logSink?.invoke(
                "LAUNCHER: WARNING failed to make app displays ignore orientation requests $failed (read-back is not true)" +
                    " - portrait apps may rotate the virtual display, causing a wrong picture ratio and touch drift",
            )
        }
    }

    /**
     * Sets the ignore-orientation policy of a single display.
     *
     * @param verify when true, read back to verify (**only for the session-setup path** - that path is already on a background thread,
     *  and a policy that does not take effect would rotate the whole display, so it must be confirmed). The cleanup path passes false, to
     * avoid triggering a chain of
     *   shell round trips (the root cause of the ANR, 2026-10-18).
     * @return always true when verify=false (only means the command was posted)
     */
    private fun setIgnoreOrientationRequest(
        displayId: Int,
        enabled: Boolean,
        verify: Boolean = true,
    ): Boolean {
        if (displayId < 0) return true
        val value = if (enabled) "true" else "false"
        Shell.exec("cmd window set-ignore-orientation-request -d $displayId $value", timeoutMs = 3_000)
        if (!verify) return true
        val readBack =
            Shell
                .exec("cmd window get-ignore-orientation-request -d $displayId", timeoutMs = 3_000)
                .output
        return readBack.contains(value)
    }

    data class AppEntry(
        val component: ComponentName,
        val label: String,
        val icon: Drawable,
    )
}

/**
 * **Dedup and filtering** of app scan results (the pure-function part of [VirtualLauncher.scanLaunchableApps]).
 *
 * Extracted for unit testing: the old implementation used `take(200)` **placed before sorting**, which on devices with many apps
 * cut off the tail in the system's return order, seen as "a few apps occasionally missing" (user report 2026-10-23).
 *
 * @param candidates packageName sequence from the system `queryIntentActivities` (original order kept)
 * @param selfPackage this app's package name (does not appear on the desktop)
 */
internal fun dedupeLauncherPackages(
    candidates: List<String>,
    selfPackage: String,
): List<String> {
    val seen = HashSet<String>(candidates.size)
    return candidates.filter { pkg -> pkg != selfPackage && seen.add(pkg) }
}

internal fun dockHit(
    x: Int,
    y: Int,
    bottom: Boolean,
    right: Boolean,
    appHeight: Int,
    width: Int,
    strip: Int,
): Boolean =
    when {
        bottom -> y >= appHeight
        right -> x >= width - strip
        else -> x < strip
    }

/** Every transport supplies its own negotiated ceiling. The display preference can only lower it. */
internal fun projectionFps(
    receiverFps: Int,
    preference: Int,
): Int = minOf(receiverFps.coerceIn(1, 60), preference.coerceIn(1, 60))
