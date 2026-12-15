package io.github.ezn24.droidcar.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.ezn24.droidcar.render.CarMotion
import io.github.ezn24.droidcar.render.OverlayCard
import io.github.ezn24.droidcar.ui.WallpaperStore
import io.github.ezn24.droidcar.util.Bg

/**
 * A frosted card that slides out from under the dock next to the dock button that opened it, and back under it
 * (mini player, volume; user requests 2026-12-10: "retract under the dock", "volume as a popup too"). Drawn by the
 * compositor below the dock ([OverlayCard.belowDock]), so the dock covers it while it travels; no window on the app's
 * display, so the app under it keeps running and a tap outside the card still reaches the app. One popup at a time.
 */
abstract class DockPopup(
    private val threadName: String,
) {
    /** A tap target inside the card bitmap (bitmap coordinates). */
    class Zone(
        val rect: RectF,
        val action: () -> Unit,
    )

    /** Draws the card body and returns its bitmap with the tap targets; background thread. */
    protected abstract fun render(
        scale: Float,
        maxWidth: Float,
        night: Boolean,
    ): Pair<Bitmap, List<Zone>>

    /** Tap on the card outside every zone. */
    protected open fun onBodyTap() = Unit

    protected open val autoCloseMs: Long = 8_000L

    protected open fun onOpened() = Unit

    protected open fun onClosed() = Unit

    private val handler = Handler(Looper.getMainLooper())
    private var open = false
    private var animation: Runnable? = null
    private var autoClose: Runnable? = null
    private var origin: RectF? = null
    private var bar = true

    @Volatile private var rest: OverlayCard? = null

    @Volatile private var shown: OverlayCard? = null

    @Volatile private var zones: List<Zone> = emptyList()

    @Volatile private var held = false
    private var downX = 0f
    private var downY = 0f

    fun isOpen(): Boolean = open

    /** Dock button: open next to [button] or close. [barForm] = the dock is a bottom bar. */
    fun toggle(
        button: RectF?,
        barForm: Boolean,
    ) {
        handler.post {
            if (open) {
                hideNow()
            } else {
                current?.takeIf { it !== this }?.hide()
                current = this
                origin = button
                bar = barForm
                open = true
                onOpened()
                rerender(animateIn = true)
            }
        }
    }

    fun hide() {
        handler.post { if (open) hideNow() }
    }

    /** Content changed (track, level): draw it again in place. Any thread. */
    fun refresh() {
        handler.post { if (open) rerender(animateIn = false) }
    }

    /** Restart the auto-close countdown (a tap inside the card). */
    protected fun keepOpen() {
        handler.post { if (open) armAutoClose() }
    }

    private fun rerender(animateIn: Boolean) {
        val night = VirtualLauncher.appContext()?.let { WallpaperStore.isNight(it) } ?: true
        val button = origin
        val barForm = bar
        Bg.run(threadName) {
            val area = VirtualLauncher.appAreaRect() ?: return@run
            val scale = (minOf(VirtualLauncher.streamWidthPx, VirtualLauncher.streamHeightPx) / 540f).coerceIn(0.5f, 3f)
            val (bitmap, z) = render(scale, area.width().toFloat(), night)
            // The bitmap has a 10 px x scale shadow margin around the card body; the body sits [gap] off the dock
            val gap = 8f * scale - SHADOW_PX * scale
            val w = bitmap.width.toFloat()
            val h = bitmap.height.toFloat()
            val left: Float
            val top: Float
            if (barForm) {
                val anchor = button?.centerX() ?: (area.right - w / 2f)
                left = (anchor - w / 2f).coerceIn(area.left.toFloat(), area.right - w)
                top = area.bottom - h - gap
            } else {
                val anchor = button?.centerY() ?: (area.top + area.height() / 2f)
                left = if (VirtualLauncher.dockOnRight) area.right - w - gap else area.left + gap
                top = (anchor - h / 2f).coerceIn(area.top.toFloat(), area.bottom - h)
            }
            val card =
                OverlayCard(
                    bitmap,
                    left,
                    top,
                    left + w,
                    top + h,
                    glassRadius = 20f * scale,
                    glassInset = SHADOW_PX * scale,
                    belowDock = true,
                )
            handler.post {
                if (!open) return@post
                rest = card
                zones = z
                if (animateIn) animate(opening = true) else publish(card)
                armAutoClose()
            }
        }
    }

    private fun armAutoClose() {
        autoClose?.let { handler.removeCallbacks(it) }
        autoClose = Runnable { if (open) hideNow() }.also { handler.postDelayed(it, autoCloseMs) }
    }

    private fun hideNow() {
        open = false
        if (current === this) current = null
        autoClose?.let { handler.removeCallbacks(it) }
        onClosed()
        if (rest == null) {
            publish(null)
            return
        }
        animate(opening = false)
    }

    /** Session end: gone at once. */
    fun clear() {
        handler.post {
            if (open) onClosed()
            open = false
            if (current === this) current = null
            animation?.let { handler.removeCallbacks(it) }
            autoClose?.let { handler.removeCallbacks(it) }
            rest = null
            zones = emptyList()
            held = false
            publish(null)
        }
    }

    private fun publish(card: OverlayCard?) {
        shown = card
        VirtualLauncher.setDockPopupOverlay(this, card)
    }

    /**
     * Slides out from under the dock with [CarMotion.OPEN] (the dock draws over it while it travels) and back under it
     * on close; only the position changes, so the bitmap is not uploaded again.
     */
    private fun animate(opening: Boolean) {
        animation?.let { handler.removeCallbacks(it) }
        val card = rest ?: return
        val w = card.right - card.left
        val h = card.bottom - card.top
        // Hidden position: tucked under the dock edge it came from. Beside a floating pill the strip is see-through, so the
        // card was seen travelling in from the screen edge (user report 2026-12-10): there it grows out of its button
        val grow = VirtualLauncher.dockFloatingNow()
        val button = origin
        val hiddenLeft =
            when {
                bar -> card.left
                VirtualLauncher.dockOnRight -> VirtualLauncher.dockLeftPx.toFloat()
                else -> VirtualLauncher.dockWidthPx - w
            }
        val hiddenTop = if (bar) VirtualLauncher.appHeightPx.toFloat() else card.top
        val start = SystemClock.uptimeMillis()
        val spring = CarMotion.OPEN
        val frame =
            object : Runnable {
                override fun run() {
                    val elapsed = SystemClock.uptimeMillis() - start
                    val p =
                        if (opening) {
                            spring.at(elapsed)
                        } else {
                            val t = (elapsed / CLOSE_MS.toFloat()).coerceIn(0f, 1f)
                            1f - t * t
                        }
                    if (grow && button != null) {
                        // From the button's rectangle to the card's, the bitmap scaled (no new upload)
                        fun lerp(
                            a: Float,
                            b: Float,
                        ) = a + (b - a) * p
                        val k = (lerp(button.width(), w) / w).coerceIn(0.05f, 1.05f)
                        publish(
                            OverlayCard(
                                card.bitmap,
                                lerp(button.left, card.left),
                                lerp(button.top, card.top),
                                lerp(button.right, card.right),
                                lerp(button.bottom, card.bottom),
                                alpha = (p / 0.4f).coerceIn(0f, 1f),
                                glassRadius = card.glassRadius * k,
                                glassInset = card.glassInset * k,
                                belowDock = false,
                            ),
                        )
                    } else {
                        val left = hiddenLeft + (card.left - hiddenLeft) * p
                        val top = hiddenTop + (card.top - hiddenTop) * p
                        publish(
                            OverlayCard(
                                card.bitmap,
                                left,
                                top,
                                left + w,
                                top + h,
                                alpha = (0.35f + 0.65f * p).coerceIn(0f, 1f),
                                glassRadius = card.glassRadius,
                                glassInset = card.glassInset,
                                belowDock = true,
                            ),
                        )
                    }
                    val done = if (opening) elapsed >= spring.settleMs else elapsed >= CLOSE_MS
                    if (!done) {
                        handler.postDelayed(this, FRAME_MS)
                    } else {
                        animation = null
                        if (opening) {
                            publish(card)
                        } else {
                            rest = null
                            zones = emptyList()
                            publish(null)
                        }
                    }
                }
            }
        animation = frame
        frame.run()
    }

    /** Touch from the car (stream coordinates); true = the card takes it. A tap outside closes it and goes on. */
    fun onContact(
        down: Boolean,
        x: Float,
        y: Float,
    ): Boolean {
        val card = shown
        if (!held) {
            if (card == null || !down) return false
            if (!card.contains(x, y)) {
                // A tap on the dock is left to the dock: its button toggles the card itself (closing here too made that
                // tap reopen it, ChairPlay 2026-12-10)
                if (!inDock(x, y)) hide()
                return false
            }
            held = true
            downX = x
            downY = y
            return true
        }
        if (down) return true
        held = false
        val resting = rest ?: return true
        if (kotlin.math.abs(x - downX) + kotlin.math.abs(y - downY) > 30f) return true
        val bx = downX - resting.left
        val by = downY - resting.top
        keepOpen()
        val zone = zones.firstOrNull { it.rect.contains(bx, by) }
        if (zone != null) zone.action() else onBodyTap()
        return true
    }

    private fun inDock(
        x: Float,
        y: Float,
    ): Boolean = VirtualLauncher.inDock(x.toInt(), y.toInt())

    companion object {
        private const val FRAME_MS = 16L
        private const val CLOSE_MS = 170L

        /** Shadow margin around the card body in the bitmap, design px (x scale). */
        const val SHADOW_PX = 10f

        @Volatile
        var current: DockPopup? = null
            private set

        fun hideAll() {
            current?.hide()
        }

        /** Touch routing: the open popup first. */
        fun onContact(
            down: Boolean,
            x: Float,
            y: Float,
        ): Boolean = current?.onContact(down, x, y) == true

        /** Frosted card body with its shadow, as the notification banner draws it; returns the body rectangle. */
        fun drawBody(
            canvas: Canvas,
            width: Int,
            height: Int,
            scale: Float,
            night: Boolean,
        ): RectF {
            val shadow = SHADOW_PX * scale
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val radius = 20f * scale
            val card = RectF(shadow, shadow, width - shadow, height - shadow)
            paint.color = 0xFF000000.toInt()
            paint.setShadowLayer(shadow * 0.8f, 0f, 2f * scale, 0x59000000)
            canvas.drawRoundRect(card, radius, radius, paint)
            paint.clearShadowLayer()
            paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
            canvas.drawRoundRect(card, radius, radius, paint)
            paint.xfermode = null
            paint.color = if (night) 0x9E2C2C2E.toInt() else 0xB8F2F2F7.toInt()
            canvas.drawRoundRect(card, radius, radius, paint)
            return card
        }
    }
}
