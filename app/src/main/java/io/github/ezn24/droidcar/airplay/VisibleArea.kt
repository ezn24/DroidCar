package io.github.ezn24.droidcar.airplay

/**
 * The part of the main display the driver can see. Some head units draw their own things over the CarPlay picture: the
 * CFMOTO 1000MT-X covers the top 224 of 1280 rows with its instruments (issue #1; `/info` dumps of two of these bikes in
 * cfraz89/slipstream). Everything outside is left black and nothing of ours is placed there.
 *
 * What counts, in `/info`:
 * - `displayPanels[].initialVideoStreams[]` naming the main display with an origin, when the panel is exactly as large as
 *   the display: the stream then starts that far inside the panel. A larger panel only says where the display sits on it.
 * - the display's view area when it declares exactly one (several = layouts the car switches between);
 * - that area's `safeArea`, unless `drawUIOutsideSafeArea` is true (Buick).
 * What a car reports can be too small (one of the two bikes says 80), so manual insets from the settings are added: the
 * larger one wins per side.
 */
object VisibleArea {
    data class Rect(
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int,
    )

    /** Hidden part of each side in percent of the display. */
    data class Insets(
        val left: Int = 0,
        val top: Int = 0,
        val right: Int = 0,
        val bottom: Int = 0,
    )

    /** What the car reports; the whole display when it reports nothing usable. [uuidText] = how /info uuids are compared. */
    fun reported(
        info: Map<*, *>?,
        display: Map<*, *>?,
        width: Int,
        height: Int,
        uuidText: (Any?) -> String?,
    ): Rect {
        var rect = Rect(0, 0, width, height)
        val uuid = uuidText(display?.get("uuid") ?: display?.get("UUID"))
        for (panel in maps(info?.get("displayPanels"))) {
            if (number(panel, "widthPixels") != width || number(panel, "heightPixels") != height) continue
            val stream =
                maps(panel["initialVideoStreams"])
                    .firstOrNull { uuid != null && uuidText(it["uuid"]).equals(uuid, ignoreCase = true) } ?: continue
            val x = (number(stream, "originXPixels") ?: 0).coerceAtLeast(0)
            val y = (number(stream, "originYPixels") ?: 0).coerceAtLeast(0)
            rect = intersect(rect, Rect(x, y, width - x, height - y))
        }
        maps(display?.get("viewAreas")).singleOrNull()?.let { area ->
            rectOf(area)?.let { rect = intersect(rect, it) }
            val safe = area["safeArea"] as? Map<*, *>
            if (safe != null && safe["drawUIOutsideSafeArea"] != true) rectOf(safe)?.let { rect = intersect(rect, it) }
        }
        return if (usable(rect, width, height)) rect else Rect(0, 0, width, height)
    }

    /** Some GM displays permit decorative content outside the safe area, including the curved CT5. */
    internal fun advisory(
        info: Map<*, *>?,
        display: Map<*, *>?,
        width: Int,
        height: Int,
    ): Rect? {
        if (io.github.ezn24.droidcar.HeadUnitProfile
                .identify(info?.get("manufacturer"), info?.get("model")) !=
            io.github.ezn24.droidcar.HeadUnitProfile.CADILLAC_A2LL
        ) {
            return null
        }
        if (width != 1896 || height != 554 || number(display ?: return null, "type") != 110) return null
        val area = maps(display["viewAreas"]).singleOrNull() ?: return null
        if (rectOf(area) != Rect(0, 0, width, height)) return null
        val safe = area["safeArea"] as? Map<*, *> ?: return null
        if (safe["drawUIOutsideSafeArea"] != true) return null
        val r = rectOf(safe) ?: return null
        return r.takeIf { it == Rect(178, 74, 1344, 474) }
    }

    /** [reported] with the manual [insets] applied, in the pixels of a [streamW] x [streamH] stream, all even. */
    fun inStream(
        reported: Rect,
        insets: Insets,
        width: Int,
        height: Int,
        streamW: Int,
        streamH: Int,
    ): Rect {
        val whole = Rect(0, 0, streamW, streamH)
        if (width <= 0 || height <= 0) return whole

        fun hidden(
            pixels: Int,
            percent: Int,
            size: Int,
            stream: Int,
        ) = evenUp(maxOf(pixels.toFloat() / size, percent / 100f) * stream)

        val left = hidden(reported.left, insets.left, width, streamW)
        val top = hidden(reported.top, insets.top, height, streamH)
        val right = hidden(width - reported.left - reported.width, insets.right, width, streamW)
        val bottom = hidden(height - reported.top - reported.height, insets.bottom, height, streamH)
        val rect = Rect(left, top, (streamW - left - right) / 2 * 2, (streamH - top - bottom) / 2 * 2)
        return if (usable(rect, streamW, streamH)) rect else whole
    }

    /** The outer transport may already have removed reported edges. Subtract them exactly once. */
    internal fun manualWithin(
        visible: Rect?,
        streamWidth: Int,
        streamHeight: Int,
        width: Int,
        height: Int,
        insets: Insets,
    ): Rect {
        val whole = Rect(0, 0, width, height)
        val base =
            visible?.takeIf { it.width == width && it.height == height }
                ?: return inStream(whole, insets, width, height, width, height)
        val rect = inStream(base, insets, streamWidth, streamHeight, streamWidth, streamHeight)
        if (rect.width > width || rect.height > height || rect.left < base.left || rect.top < base.top) return whole
        return rect.copy(left = rect.left - base.left, top = rect.top - base.top)
    }

    private fun evenUp(value: Float): Int = ((kotlin.math.ceil(value - 0.01f).toInt() + 1) / 2) * 2

    /** Less than 40% of a side is more likely a misread than a car that hides most of CarPlay (30% + 30% by hand fits). */
    private fun usable(
        rect: Rect,
        width: Int,
        height: Int,
    ) = rect.width * 100 >= width * 39 && rect.height * 100 >= height * 39

    private fun intersect(
        a: Rect,
        b: Rect,
    ): Rect {
        val left = maxOf(a.left, b.left)
        val top = maxOf(a.top, b.top)
        val right = minOf(a.left + a.width, b.left + b.width)
        val bottom = minOf(a.top + a.height, b.top + b.height)
        return Rect(left, top, (right - left).coerceAtLeast(0), (bottom - top).coerceAtLeast(0))
    }

    private fun rectOf(m: Map<*, *>): Rect? {
        val w = number(m, "widthPixels") ?: return null
        val h = number(m, "heightPixels") ?: return null
        if (w <= 0 || h <= 0) return null
        return Rect((number(m, "originXPixels") ?: 0).coerceAtLeast(0), (number(m, "originYPixels") ?: 0).coerceAtLeast(0), w, h)
    }

    private fun maps(value: Any?): List<Map<*, *>> = (value as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }

    private fun number(
        m: Map<*, *>,
        key: String,
    ): Int? = (m[key] as? Number)?.toInt()
}
