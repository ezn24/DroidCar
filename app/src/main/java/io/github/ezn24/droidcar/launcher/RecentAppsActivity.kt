package io.github.ezn24.droidcar.launcher

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.ui.WallpaperStore
import io.github.ezn24.droidcar.util.Bg

/**
 * Background app management (head-unit side). Changed 2026-11-17 to the same visual as the CarPlay home screen: same wallpaper
 * slice as the desktop, 4-column large icons + names; a "-" at the icon's top-left closes it (like iOS edit mode), tapping the icon
 * switches to it;
 * top bar: back - title - "close all" capsule.
 *
 * Shows only apps opened during this connection ([VirtualLauncher.sessionApps]); icons / labels and shell queries all run in the
 * background.
 */
class RecentAppsActivity : AppCompatActivity() {
    private data class Entry(
        val component: ComponentName,
        val title: String,
        val icon: Bitmap,
    )

    private lateinit var grid: GridLayout
    private lateinit var status: TextView
    private lateinit var empty: TextView
    private lateinit var closeAll: TextView
    private var entries = emptyList<Entry>()
    private var busy = false
    private lateinit var column: LinearLayout
    private var leaving = false
    private var cellsShown = false

    /** Left inset (window pixels) that keeps the content clear of the dock on the full-width desktop display. */
    private var bodyHorizontalInsets = 0

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private val jigglers = ArrayList<android.animation.ObjectAnimator>()

    /**
     * iOS edit-mode wiggle: each icon rocks about ±1.5° with its own phase, which says "these can be removed" the way
     * the home screen does. It runs for ~2.6 s after the page opens and then settles: an endless wiggle redrew the
     * display on every vsync, so the compositor and encoder ran at full rate and bitrate the whole time the page was open.
     */
    private fun jiggle(view: View) {
        val phase = (jigglers.size % 3) * 40L
        android.animation.ObjectAnimator
            .ofFloat(view, View.ROTATION, -1.5f, 1.5f)
            .apply {
                duration = 130
                repeatCount = JIGGLE_SWINGS
                repeatMode = android.animation.ValueAnimator.REVERSE
                startDelay = phase
                interpolator = android.view.animation.LinearInterpolator()
                addListener(
                    object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            view
                                .animate()
                                .rotation(0f)
                                .setDuration(120)
                                .start()
                        }
                    },
                )
                start()
            }.also { jigglers += it }
    }

    override fun onDestroy() {
        jigglers.forEach { it.cancel() }
        jigglers.clear()
        super.onDestroy()
    }

    private fun pill(color: Int) =
        GradientDrawable().apply {
            cornerRadius = dp(100).toFloat()
            setColor(color)
        }

    override fun onPause() {
        io.github.ezn24.droidcar.input.KnobFocus
            .onOwnScreenPaused(this)
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Only inset the interactive rows. The wallpaper spans the entire window.
        val displayId = display?.displayId ?: -1
        val onGrid = displayId >= 0 && displayId == VirtualLauncher.gridDisplayId
        val bodyInsets = if (onGrid) VirtualLauncher.gridBand(above = dp(62)) else ControlInsets()
        bodyHorizontalInsets = bodyInsets.left + bodyInsets.right
        val usableHeight = resources.displayMetrics.heightPixels - bodyInsets.top - bodyInsets.bottom
        val headerInsets = if (onGrid) VirtualLauncher.gridBand(dp(10), (usableHeight - dp(62)).coerceAtLeast(0)) else ControlInsets()
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF090B12.toInt()) }
        addWallpaper(root, displayId)
        // Dim the wallpaper so icons and text stay readable (matches the desktop look, a bit darker to mark the "manage state")
        root.addView(View(this).apply { setBackgroundColor(0x59000000) }, FrameLayout.LayoutParams(-1, -1))

        column =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), bodyInsets.top + dp(10), dp(16), bodyInsets.bottom + dp(8))
            }
        column.addView(
            buildHeader(),
            LinearLayout.LayoutParams(-1, dp(52)).apply {
                leftMargin = headerInsets.left
                rightMargin = headerInsets.right
            },
        )
        status =
            TextView(this).apply {
                textSize = 13f
                setTextColor(0xCCFFFFFF.toInt())
                gravity = Gravity.CENTER
                visibility = View.GONE
            }
        column.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })

        val body = FrameLayout(this)
        grid =
            GridLayout(this).apply {
                columnCount = COLUMNS
                setPadding(0, dp(6), 0, dp(6))
            }
        body.addView(ScrollView(this).apply { addView(grid, FrameLayout.LayoutParams(-1, -2)) }, FrameLayout.LayoutParams(-1, -1))
        empty =
            TextView(this).apply {
                textSize = 17f
                setTextColor(0xB3FFFFFF.toInt())
                gravity = Gravity.CENTER
                visibility = View.GONE
            }
        body.addView(empty, FrameLayout.LayoutParams(-1, -1))
        column.addView(
            body,
            LinearLayout.LayoutParams(-1, 0, 1f).apply {
                leftMargin = bodyInsets.left
                rightMargin = bodyInsets.right
            },
        )
        root.addView(column, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        // Enter like an app opening (user request 2026-12-10, CarMotion): the content grows out of the button that opened it
        // while the wallpaper behind it blurs; without a button it rises and fades in as before
        column.alpha = 0f
        val origin = intent?.getFloatArrayExtra(EXTRA_ORIGIN)?.takeIf { it.size == 4 }
        if (origin == null) {
            column.translationY = dp(24).toFloat()
            column.scaleX = 0.97f
            column.scaleY = 0.97f
            column
                .animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(ENTER_MS)
                .setInterpolator(android.view.animation.DecelerateInterpolator(2f))
                .start()
        } else {
            column.post { growFrom(column, origin, displayId) }
        }
        onBackPressedDispatcher.addCallback(this) { leave() }
    }

    /** Grows [column] out of [origin] (stream coordinates) with the app-opening spring; the wallpaper blurs behind it. */
    private fun growFrom(
        column: View,
        origin: FloatArray,
        displayId: Int,
    ) {
        val scale = VirtualLauncher.gridScale().coerceAtLeast(1f)
        val offsetX = VirtualLauncher.displayOriginX(displayId).toFloat()
        val at = IntArray(2)
        column.getLocationInWindow(at)
        // Origin in this window's pixels
        val ox = ((origin[0] + origin[2]) / 2f - offsetX) * scale
        val oy = (origin[1] + origin[3]) / 2f * scale
        val ow = (origin[2] - origin[0]) * scale
        val start = (ow / column.width.coerceAtLeast(1)).coerceIn(0.05f, 1f)
        column.pivotX = 0f
        column.pivotY = 0f
        val fromX = ox - at[0] - column.width * start / 2f
        val fromY = oy - at[1] - column.height * start / 2f
        column.scaleX = start
        column.scaleY = start
        column.translationX = fromX
        column.translationY = fromY
        val spring =
            io.github.ezn24.droidcar.render.CarMotion.OPEN
        column
            .animate()
            .scaleX(1f)
            .scaleY(1f)
            .translationX(0f)
            .translationY(0f)
            .setDuration(spring.settleMs)
            .setInterpolator(spring.interpolator())
            .withEndAction {
                column.pivotX = column.width / 2f
                column.pivotY = column.height / 2f
            }.start()
        column
            .animate()
            .alpha(1f)
            .setDuration(spring.settleMs / 2)
            .start()
        blurWallpaper()
    }

    /** CarPlay blurs the home screen behind an opening app; here the wallpaper behind the list blurs in over the same time. */
    private fun blurWallpaper() {
        val view = wallpaperView ?: return
        val max = 18f * resources.displayMetrics.density
        android.animation.ValueAnimator.ofFloat(0f, max).apply {
            duration = io.github.ezn24.droidcar.render.CarMotion.OPEN.settleMs
            addUpdateListener {
                val r = (it.animatedValue as Float).coerceAtLeast(0.01f)
                view.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(r, r, android.graphics.Shader.TileMode.CLAMP))
            }
            start()
        }
    }

    /** Top bar: round back button - title (centered) - close-all capsule. */
    private fun buildHeader(): View {
        val header = FrameLayout(this)
        header.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_chev_left)
                setColorFilter(Color.WHITE)
                background = pill(0x33FFFFFF)
                setPadding(dp(10), dp(10), dp(10), dp(10))
                contentDescription = getString(R.string.recent_back)
                isFocusable = true
                setOnClickListener { leave() }
            },
            FrameLayout.LayoutParams(dp(44), dp(44), Gravity.START or Gravity.CENTER_VERTICAL),
        )
        // iOS large title, left-aligned next to the back button
        header.addView(
            TextView(this).apply {
                text = getString(R.string.recent_apps)
                textSize = 26f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER_VERTICAL
                setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), 0x66000000)
            },
            FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL).apply { leftMargin = dp(56) },
        )
        // Destructive action in iOS red on a frosted pill
        closeAll =
            TextView(this).apply {
                text = getString(R.string.recent_close_all)
                textSize = 16f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(0xFFFF453A.toInt())
                gravity = Gravity.CENTER
                background = pill(0xE6F2F2F7.toInt())
                setPadding(dp(18), 0, dp(18), 0)
                isFocusable = true
                setOnClickListener { if (!busy) close(entries.map { it.component.packageName }.toSet()) }
            }
        header.addView(closeAll, FrameLayout.LayoutParams(-2, dp(40), Gravity.END or Gravity.CENTER_VERTICAL))
        return header
    }

    /** Same wallpaper slice as the desktop (whole canvas aspectFill, offset by the dock position to reveal the app area). */
    private fun addWallpaper(
        root: FrameLayout,
        displayId: Int,
    ) {
        val scale = VirtualLauncher.gridScale()
        val canvasWidth = (VirtualLauncher.streamWidthPx * scale).toInt()
        val canvasHeight = (VirtualLauncher.streamHeightPx * scale).toInt()
        if (canvasWidth <= 0 || canvasHeight <= 0) return
        val view =
            ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_XY
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                alpha = 0f
            }
        wallpaperView = view
        root.addView(
            view,
            FrameLayout.LayoutParams(canvasWidth, canvasHeight).apply {
                // Stream x of this window's left edge: 0 on the full-width desktop display, the dock width elsewhere
                leftMargin = -(VirtualLauncher.displayOriginX(displayId) * scale).toInt()
            },
        )
        Bg.run("wallpaper-recents") {
            val bitmap = runCatching { WallpaperStore.aspectFillCanvas(this, canvasWidth, canvasHeight) }.getOrNull()
            if (bitmap != null) {
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    view.setImageBitmap(bitmap)
                    view
                        .animate()
                        .alpha(1f)
                        .setDuration(WALLPAPER_FADE_MS)
                        .start()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        io.github.ezn24.droidcar.input.KnobFocus
            .onOwnScreenResumed(this)
        load()
    }

    override fun onStop() {
        super.onStop()
        if (!isFinishing) finishAndRemoveTask()
    }

    private fun leave() {
        if (leaving) return
        leaving = true
        VirtualLauncher.goGrid()
        animateOut { finishAndRemoveTask() }
    }

    /** Exit: the content sinks and fades before the window goes, so leaving does not cut straight to the desktop. */
    private fun animateOut(then: () -> Unit) {
        column
            .animate()
            .alpha(0f)
            .translationY(dp(16).toFloat())
            .scaleX(0.97f)
            .scaleY(0.97f)
            .setDuration(EXIT_MS)
            .setInterpolator(android.view.animation.AccelerateInterpolator(1.5f))
            .withEndAction(then)
            .start()
    }

    private fun busy(value: Boolean) {
        busy = value
        closeAll.isEnabled = !value && entries.isNotEmpty()
        closeAll.alpha = if (closeAll.isEnabled) 1f else 0.4f
        grid.alpha = if (value) 0.5f else 1f
    }

    private fun showStatus(message: String?) {
        status.text = message.orEmpty()
        status.visibility = if (message.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    private fun load(message: String? = null) {
        if (busy) return
        busy(true)
        showStatus(message)
        Bg.run("recent-apps") {
            val result =
                runCatching {
                    val cached = VirtualLauncher.peekCachedApps().orEmpty().associateBy { it.component.packageName }
                    VirtualLauncher.sessionApps().map { component ->
                        val pkg = component.packageName
                        val app = cached[pkg]
                        val info = runCatching { packageManager.getApplicationInfo(pkg, 0) }.getOrNull()
                        val title = app?.label ?: info?.loadLabel(packageManager)?.toString() ?: pkg
                        val icon = app?.icon ?: info?.loadIcon(packageManager) ?: packageManager.defaultActivityIcon
                        Entry(component, title, AppIcons.rounded(icon, 144, cache = false))
                    }
                }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result
                    .onSuccess {
                        val same = it.map { e -> e.component } == entries.map { e -> e.component } && grid.childCount == it.size
                        entries = it
                        if (!same) render()
                    }.onFailure { showStatus(getString(R.string.recent_read_failed)) }
                busy(false)
            }
        }
    }

    /** 4-column icon grid: cell width = content width / 4, icon takes ~46% of the cell width (same look as the desktop grid). */
    private fun render() {
        jigglers.forEach { it.cancel() }
        jigglers.clear()
        grid.removeAllViews()
        empty.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        empty.text = getString(R.string.recent_empty)
        if (entries.isEmpty()) return
        val contentWidth = resources.displayMetrics.widthPixels - column.paddingLeft - column.paddingRight - bodyHorizontalInsets
        val cellWidth = (contentWidth / COLUMNS).coerceAtLeast(1)
        val iconSize = (cellWidth * 0.46f).toInt().coerceIn(dp(48), dp(96))
        val badge = (iconSize * 0.30f).toInt().coerceAtLeast(dp(22))
        val stagger = !cellsShown
        cellsShown = true
        entries.forEachIndexed { index, entry ->
            val view = cell(entry, iconSize, badge)
            grid.addView(view, GridLayout.LayoutParams().apply { width = cellWidth })
            // First fill: cells pop in one after another (later reloads after closing an app stay still)
            if (stagger) {
                view.alpha = 0f
                view.scaleX = 0.88f
                view.scaleY = 0.88f
                view
                    .animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setStartDelay(CELL_DELAY_MS + index * CELL_STAGGER_MS)
                    .setDuration(CELL_MS)
                    .setInterpolator(android.view.animation.OvershootInterpolator(1.2f))
                    .start()
            }
        }
    }

    private fun cell(
        entry: Entry,
        iconSize: Int,
        badge: Int,
    ): View {
        val cell =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, dp(10), 0, dp(10))
                isFocusable = true
                contentDescription = getString(R.string.recent_open_app, entry.title)
                setOnClickListener { if (!busy) open(entry) }
            }
        // Icon + close badge at the top-left (the badge overflows outward by half, sitting on the icon corner)
        val iconFrame = FrameLayout(this).apply { clipChildren = false }
        val inset = badge / 3
        iconFrame.addView(
            ImageView(this).apply {
                setImageBitmap(entry.icon)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            FrameLayout.LayoutParams(iconSize, iconSize).apply {
                leftMargin = inset
                topMargin = inset
            },
        )
        iconFrame.addView(
            TextView(this).apply {
                text = "−"
                textSize = 16f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                includeFontPadding = false
                background =
                    GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(0xF02C2C2E.toInt())
                        setStroke(dp(1), 0x66FFFFFF)
                    }
                isFocusable = true
                contentDescription = getString(R.string.recent_close_app, entry.title)
                setOnClickListener { if (!busy) close(setOf(entry.component.packageName)) }
            },
            FrameLayout.LayoutParams(badge, badge, Gravity.TOP or Gravity.START),
        )
        cell.addView(iconFrame, LinearLayout.LayoutParams(iconSize + inset, iconSize + inset))
        jiggle(iconFrame)
        cell.addView(
            TextView(this).apply {
                text = entry.title
                textSize = 13f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setShadowLayer(dp(2).toFloat(), 0f, dp(1).toFloat(), 0x99000000.toInt())
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) },
        )
        return cell
    }

    private fun open(entry: Entry) {
        busy(true)
        Bg.run("recent-open") {
            val ok = runCatching { VirtualLauncher.launchApp(entry.component) }.getOrDefault(false)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (ok) {
                    leaving = true
                    animateOut { finishAndRemoveTask() }
                } else {
                    busy(false)
                    showStatus(getString(R.string.recent_open_failed))
                }
            }
        }
    }

    private fun close(packages: Set<String>) {
        if (packages.isEmpty()) return
        busy(true)
        // The closed cells shrink away while the shell call runs
        for (i in 0 until grid.childCount) {
            val pkg = entries.getOrNull(i)?.component?.packageName ?: continue
            if (pkg in packages) {
                grid
                    .getChildAt(i)
                    .animate()
                    .alpha(0f)
                    .scaleX(0.7f)
                    .scaleY(0.7f)
                    .setDuration(CELL_MS)
                    .start()
            }
        }
        Bg.run("recent-close") {
            val ok = runCatching { VirtualLauncher.closeVehicleApps(packages) }.getOrDefault(false)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (ok) removeCells(packages)
                busy(false)
                load(if (ok) null else getString(R.string.recent_close_failed))
            }
        }
    }

    /**
     * Takes the closed cells out and slides the rest into their new places (each cell is translated back to where it was,
     * then animated to zero), instead of the old full re-render where the following icons jumped forward.
     */
    private fun removeCells(packages: Set<String>) {
        val before = HashMap<View, Pair<Float, Float>>()
        val gone = ArrayList<View>()
        for (i in 0 until grid.childCount) {
            val child = grid.getChildAt(i)
            val pkg = entries.getOrNull(i)?.component?.packageName
            if (pkg != null && pkg in packages) gone += child else before[child] = child.left.toFloat() to child.top.toFloat()
        }
        if (gone.isEmpty()) return
        gone.forEach { grid.removeView(it) }
        entries = entries.filterNot { it.component.packageName in packages }
        empty.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        grid.viewTreeObserver.addOnPreDrawListener(
            object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    grid.viewTreeObserver.removeOnPreDrawListener(this)
                    before.forEach { (view, old) ->
                        val dx = old.first - view.left
                        val dy = old.second - view.top
                        if (dx == 0f && dy == 0f) return@forEach
                        view.translationX = dx
                        view.translationY = dy
                        view
                            .animate()
                            .translationX(0f)
                            .translationY(0f)
                            .setStartDelay(0)
                            .setDuration(REFLOW_MS)
                            .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f))
                            .start()
                    }
                    return true
                }
            },
        )
    }

    /** The wallpaper behind the list (blurred in when it opens from a button). */
    private var wallpaperView: ImageView? = null

    companion object {
        /** Stream rectangle (left, top, right, bottom) of the button that opened this screen. */
        const val EXTRA_ORIGIN = "io.github.ezn24.droidcar.recents.ORIGIN"

        /** Swings of the edit-mode wiggle (130 ms each) before the icons settle. */
        private const val JIGGLE_SWINGS = 19
        private const val COLUMNS = 4
        private const val ENTER_MS = 260L
        private const val EXIT_MS = 170L
        private const val WALLPAPER_FADE_MS = 220L
        private const val CELL_MS = 220L
        private const val CELL_DELAY_MS = 90L
        private const val CELL_STAGGER_MS = 35L
        private const val REFLOW_MS = 280L
    }
}
