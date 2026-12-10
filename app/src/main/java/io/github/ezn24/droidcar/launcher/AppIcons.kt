package io.github.ezn24.droidcar.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.Rect
import android.graphics.drawable.Drawable

/** App icon bitmap helper (iOS-style rounded corners; shared by desktop grid / dock / settings). */
object AppIcons {
    /**
     * Drawable -> rounded bitmap; [radiusFraction] is the corner radius as a fraction of the edge (about 22%).
     *
     * Renders on a copy of the Drawable (constantState.newDrawable; bounds saved/restored as a fallback):
     * instances in iconCache are shared by several screens, so calling setBounds directly would pollute other users.
     * Real-device root cause: the desktop grid rewrote the shared Drawable's bounds with its own iconSize,
     * so the dock's scaling matrix for the same instance went out of sync (icon shrank and shifted left; reproduced after tapping home
     * rebound the grid).
     */
    fun rounded(
        drawable: Drawable,
        size: Int,
        radiusFraction: Float = 0.22f,
        cache: Boolean = true,
    ): Bitmap {
        if (size <= 0) return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        // A freshly loaded drawable (app scan) would only fill the cache with entries nobody asks for again
        if (!cache) return render(drawable, size, radiusFraction)
        val key = RoundedKey(drawable, size, radiusFraction)
        roundedCache.get(key)?.let { return it }
        return render(drawable, size, radiusFraction).also { roundedCache.put(key, it) }
    }

    /** Drawable (by identity, as the shared icon cache hands them out) + size + corner fraction. */
    private data class RoundedKey(
        val drawable: Drawable,
        val size: Int,
        val radiusFraction: Float,
    )

    /**
     * Rendered tiles, ~12 MB: the desktop grid, dock and every settings list re-rasterised icons on the main thread on
     * each bind and each scroll rebind. Callers only display the bitmaps (never recycle or draw into them).
     */
    private val roundedCache =
        object : android.util.LruCache<RoundedKey, Bitmap>(12 * 1024 * 1024) {
            override fun sizeOf(
                key: RoundedKey,
                value: Bitmap,
            ): Int = value.byteCount
        }

    private fun render(
        drawable: Drawable,
        size: Int,
        radiusFraction: Float,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val radius = size * radiusFraction
        val path =
            Path().apply {
                addRoundRect(0f, 0f, size.toFloat(), size.toFloat(), radius, radius, Path.Direction.CW)
            }
        val target =
            runCatching { drawable.constantState?.newDrawable()?.mutate() }
                .getOrNull() ?: drawable
        val savedBounds = Rect(target.bounds)
        canvas.save()
        canvas.clipPath(path)
        target.setBounds(0, 0, size, size)
        target.draw(canvas)
        canvas.restore()
        target.bounds = savedBounds
        return bitmap
    }

    /**
     * Car-supplied icon (/info oemIcons) as a rounded tile. A full-bleed picture is only clipped; a glyph on a
     * transparent background gets a plate in a contrasting colour, picked from the glyph's mean luminance (Audi sends a
     * white logo on transparency, which vanished on a white plate upstream, dfa739d).
     */
    private val iconPaint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG)

    fun plated(
        source: Bitmap,
        size: Int,
        radiusFraction: Float = 0.22f,
    ): Bitmap {
        if (size <= 0) return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val scaled = Bitmap.createScaledBitmap(source, size, size, true)
        val pixels = IntArray(size * size)
        scaled.getPixels(pixels, 0, size, 0, 0, size, size)
        var left = size
        var top = size
        var right = -1
        var bottom = -1
        var luminance = 0L
        var opaque = 0
        for (y in 0 until size) {
            for (x in 0 until size) {
                val px = pixels[y * size + x]
                if ((px ushr 24) <= 32) continue
                opaque++
                luminance += (299 * ((px shr 16) and 0xFF) + 587 * ((px shr 8) and 0xFF) + 114 * (px and 0xFF)) / 1000
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
        }
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val radius = size * radiusFraction
        canvas.clipPath(
            Path().apply { addRoundRect(0f, 0f, size.toFloat(), size.toFloat(), radius, radius, Path.Direction.CW) },
        )
        // A tile drawn smaller than its canvas or with its own corners (ChairPlay's prerendered icon: a white plate showed
        // beside it and its corners did not match, user report 2026-12-10) is still a full picture: crop it to its opaque
        // block and fill the cell, then round it like every other icon
        if (right >= 0) {
            val bw = right - left + 1
            val bh = bottom - top + 1
            val filled = opaque.toFloat() / (bw * bh)
            if (filled > 0.85f && maxOf(bw, bh) >= size * 0.5f && (bw < size || bh < size)) {
                val block = Bitmap.createBitmap(scaled, left, top, bw, bh)
                val full = Bitmap.createScaledBitmap(block, size, size, true)
                canvas.drawBitmap(full, null, android.graphics.RectF(0f, 0f, size.toFloat(), size.toFloat()), iconPaint)
                if (full !== block) full.recycle()
                block.recycle()
                if (scaled !== source) scaled.recycle()
                return bitmap
            }
        }
        val box = if (right < 0) 0f else maxOf(right - left + 1, bottom - top + 1).toFloat() / size
        if (box < 0.85f && opaque > 0) {
            canvas.drawColor(if (luminance / opaque >= 140) 0xFF1C1C1E.toInt() else android.graphics.Color.WHITE)
        }
        // Into the exact square: the car's icon carries its own density, and drawBitmap(x, y) rescaled it by the ratio to this
        // canvas's, so it came out smaller in the top-left corner with only that corner rounded (ChairPlay, user report
        // 2026-12-10)
        canvas.drawBitmap(scaled, null, android.graphics.RectF(0f, 0f, size.toFloat(), size.toFloat()), iconPaint)
        if (scaled !== source) scaled.recycle()
        return bitmap
    }
}
