package io.github.ezn24.droidcar.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.audio.AudioGain
import io.github.ezn24.droidcar.media.MediaSessionsState
import io.github.ezn24.droidcar.util.Bg

/**
 * One card for media and volume behind the dock's volume button (user request 2026-12-10; a separate mini player and
 * volume card before that): what plays now (artwork, title, previous / play / next; a tap on the text opens the playing
 * app) when anything plays or is paused, then the Media and Nav volume rows with − / level / +. Levels scale what is sent
 * to the car ([AudioGain]); the phone's own volumes stay untouched. The Nav row is greyed out unless Android Auto's
 * navigation voice runs on its own channel. Slides out from under the dock, see [DockPopup].
 */
object MediaCard : DockPopup("media-card") {
    private val listener: () -> Unit = { refresh() }

    override fun onOpened() {
        MediaSessionsState.addListener(listener)
        AudioGain.addListener(listener)
    }

    override fun onClosed() {
        MediaSessionsState.removeListener(listener)
        AudioGain.removeListener(listener)
    }

    private fun mediaKey(code: Int) {
        val ctx = VirtualLauncher.appContext() ?: return
        val audio = ctx.getSystemService(android.media.AudioManager::class.java) ?: return
        audio.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code))
    }

    private fun openPlayer() {
        val pkg = MediaSessionsState.nowPlaying?.pkg ?: return
        val ctx = VirtualLauncher.appContext() ?: return
        hide()
        Bg.run("media-card-open") {
            ctx.packageManager
                .getLaunchIntentForPackage(pkg)
                ?.component
                ?.let { VirtualLauncher.launchApp(it) }
        }
    }

    private fun changeLevel(
        guidance: Boolean,
        delta: Int,
    ) {
        val ctx = VirtualLauncher.appContext() ?: return
        if (guidance) AudioGain.setGuidance(ctx, AudioGain.guidanceLevel + delta) else AudioGain.setMedia(ctx, AudioGain.mediaLevel + delta)
        refresh()
    }

    override fun render(
        scale: Float,
        maxWidth: Float,
        night: Boolean,
    ): Pair<Bitmap, List<Zone>> {
        val ctx = VirtualLauncher.appContext()
        val now = MediaSessionsState.nowPlaying?.takeIf { !it.title.isNullOrBlank() || it.playing }
        val shadow = SHADOW_PX * scale
        val pad = 12f * scale
        val mediaH = if (now != null) 84f * scale else 0f
        val rowH = 52f * scale
        val cardW = minOf(maxWidth * 0.6f, 420f * scale)
        val cardH = mediaH + rowH * 2 + pad * (if (now != null) 1f else 2f)
        val bitmap =
            Bitmap.createBitmap(
                (cardW + shadow * 2).toInt().coerceAtLeast(1),
                (cardH + shadow * 2).toInt().coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
        val canvas = Canvas(bitmap)
        val card = drawBody(canvas, bitmap.width, bitmap.height, scale, night)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        val primary = if (night) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        val secondary = if (night) 0xFF98989F.toInt() else 0xFF6C6C70.toInt()
        val zones = ArrayList<Zone>()

        // ---- Now playing ----
        if (now != null) {
            val art = mediaH - pad * 2
            val artRect = RectF(card.left + pad, card.top + pad, card.left + pad + art, card.top + pad + art)
            val artRadius = art * 0.18f
            val bitmapArt = now.art
            if (bitmapArt != null) {
                canvas.save()
                canvas.clipPath(
                    android.graphics.Path().apply { addRoundRect(artRect, artRadius, artRadius, android.graphics.Path.Direction.CW) },
                )
                canvas.drawBitmap(bitmapArt, null, artRect, Paint(Paint.FILTER_BITMAP_FLAG))
                canvas.restore()
            } else {
                paint.color = if (night) 0x33FFFFFF else 0x1A000000
                canvas.drawRoundRect(artRect, artRadius, artRadius, paint)
            }
            val cy = card.top + mediaH / 2f
            val buttonSize = 44f * scale
            val glyph = 26f * scale
            val nextRect = RectF(card.right - pad - buttonSize, cy - buttonSize / 2f, card.right - pad, cy + buttonSize / 2f)
            val playRect = RectF(nextRect).apply { offset(-buttonSize, 0f) }
            val prevRect = RectF(playRect).apply { offset(-buttonSize, 0f) }

            fun icon(
                res: Int,
                r: RectF,
            ) {
                val d = ctx?.getDrawable(res)?.mutate() ?: return
                d.setTint(primary)
                val l = (r.centerX() - glyph / 2f).toInt()
                val t = (r.centerY() - glyph / 2f).toInt()
                d.setBounds(l, t, l + glyph.toInt(), t + glyph.toInt())
                d.draw(canvas)
            }
            icon(R.drawable.ic_media_prev, prevRect)
            icon(if (now.playing) R.drawable.ic_media_pause else R.drawable.ic_media_play, playRect)
            icon(R.drawable.ic_media_next, nextRect)
            val textLeft = artRect.right + 12f * scale
            val textRight = prevRect.left - 6f * scale

            fun line(
                value: String?,
                size: Float,
                y: Float,
                color: Int,
                bold: Boolean,
            ) {
                if (value.isNullOrBlank()) return
                paint.textSize = size * scale
                paint.typeface = if (bold) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
                paint.color = color
                val clipped =
                    TextUtils.ellipsize(value.replace('\n', ' '), paint, (textRight - textLeft).coerceAtLeast(1f), TextUtils.TruncateAt.END)
                canvas.drawText(clipped.toString(), textLeft, y, paint)
            }
            line(now.title ?: ctx?.getString(R.string.dock_media), 17f, cy - 2f * scale, primary, true)
            line(now.artist, 14f, cy + 20f * scale, secondary, false)

            fun zone(r: RectF) = RectF(r.left, card.top, r.right, card.top + mediaH)
            zones += Zone(zone(prevRect)) { mediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
            zones += Zone(zone(playRect)) { mediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
            zones +=
                Zone(
                    RectF(nextRect.left, card.top, card.right + shadow, card.top + mediaH),
                ) { mediaKey(android.view.KeyEvent.KEYCODE_MEDIA_NEXT) }
            zones += Zone(RectF(card.left, card.top, textRight, card.top + mediaH)) { openPlayer() }
            // Hairline between the player and the volume rows
            paint.color = if (night) 0x26FFFFFF else 0x1A000000
            canvas.drawRect(card.left + pad, card.top + mediaH - 0.5f * scale, card.right - pad, card.top + mediaH + 0.5f * scale, paint)
        }

        // ---- Volume rows ----
        val track = if (night) 0x40FFFFFF else 0x26000000
        val guidanceOn = io.github.ezn24.droidcar.aa.AndroidAutoController.guidanceSeparated
        val labelW = 64f * scale
        val button = 48f * scale
        val rowsTop = card.top + mediaH + (if (now != null) pad / 2f else pad)
        for (row in 0..1) {
            val guidance = row == 1
            val enabled = !guidance || guidanceOn
            val top = rowsTop + rowH * row
            val cy = top + rowH / 2f
            paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
            paint.textSize = 16f * scale
            paint.color = primary
            paint.alpha = if (enabled) 255 else 90
            val label = ctx?.getString(if (guidance) R.string.dock_volume_guidance else R.string.dock_volume_media).orEmpty()
            canvas.drawText(label, card.left + pad, cy + 6f * scale, paint)
            val minus = RectF(card.left + pad + labelW, cy - button / 2f, card.left + pad + labelW + button, cy + button / 2f)
            val plus = RectF(card.right - pad - button, cy - button / 2f, card.right - pad, cy + button / 2f)
            paint.typeface = android.graphics.Typeface.DEFAULT
            paint.textSize = 28f * scale
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText("−", minus.centerX(), cy + 10f * scale, paint)
            canvas.drawText("+", plus.centerX(), cy + 10f * scale, paint)
            paint.textAlign = Paint.Align.LEFT
            val barLeft = minus.right + 8f * scale
            val barRight = plus.left - 8f * scale
            val barH = 8f * scale
            val level = if (guidance) AudioGain.guidanceLevel else AudioGain.mediaLevel
            paint.color = track
            if (!enabled) paint.alpha = ((track ushr 24) and 0xFF) / 3
            canvas.drawRoundRect(RectF(barLeft, cy - barH / 2f, barRight, cy + barH / 2f), barH / 2f, barH / 2f, paint)
            paint.color = primary
            paint.alpha = if (enabled) 255 else 90
            val fill = barLeft + (barRight - barLeft) * level / AudioGain.MAX_LEVEL.toFloat()
            if (level > 0) canvas.drawRoundRect(RectF(barLeft, cy - barH / 2f, fill, cy + barH / 2f), barH / 2f, barH / 2f, paint)
            paint.alpha = 255
            if (enabled) {
                zones += Zone(RectF(minus.left - 8f * scale, top, minus.right + 8f * scale, top + rowH)) { changeLevel(guidance, -1) }
                zones += Zone(RectF(plus.left - 8f * scale, top, card.right + shadow, top + rowH)) { changeLevel(guidance, 1) }
            }
        }
        return bitmap to zones
    }
}
