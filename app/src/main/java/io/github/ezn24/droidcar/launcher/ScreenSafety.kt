package io.github.ezn24.droidcar.launcher

import io.github.ezn24.droidcar.airplay.VisibleArea
import io.github.ezn24.droidcar.airplay.VisibleArea.Rect
import kotlin.math.ceil
import kotlin.math.sqrt

internal enum class SafetyMode { AUTO, MANUAL, OFF }

internal data class ScreenSafety(
    val mode: SafetyMode,
    val edges: VisibleArea.Insets,
    val corners: List<Int>,
) {
    /** Only physically unavailable pixels reduce the projection. Advisory and curved regions constrain controls. */
    fun canvas(
        w: Int,
        h: Int,
        reported: Rect?,
    ): Rect = if (mode == SafetyMode.OFF || reported == null) Rect(0, 0, w, h) else reported

    fun controls(
        w: Int,
        h: Int,
        reported: Rect?,
        advisory: Rect?,
    ): ControlInsets {
        val canvas = canvas(w, h, reported)
        if (mode == SafetyMode.OFF || w <= 0 || h <= 0) return ControlInsets()
        if (mode == SafetyMode.AUTO) return controlInsets(canvas, advisory ?: canvas)
        val r = VisibleArea.inStream(canvas, edges, w, h, w, h)
        val base = controlInsets(canvas, r)
        if (corners.none { it > 0 }) return base

        // Use the diagonal point on each arc. An edge already beyond that point
        // needs no extra space on that axis. Solve the other axis on the circle.
        val points =
            List(4) { i ->
                val radius = minOf(w, h) * (corners.getOrNull(i) ?: 0).coerceIn(0, 100) / 100.0
                val diagonal = radius * (1 - sqrt(0.5))

                fun clearance(
                    edge: Int,
                    other: Int,
                ): Int {
                    val distance = (radius - maxOf(other.toDouble(), diagonal)).coerceAtLeast(0.0)
                    val inset = radius - sqrt((radius * radius - distance * distance).coerceAtLeast(0.0))
                    return (ceil(inset / 2).toInt() * 2 - edge).coerceAtLeast(0)
                }
                val side = if (i % 2 == 0) r.left else w - r.left - r.width
                val vertical = if (i < 2) r.top else h - r.top - r.height
                CornerOffset(
                    clearance(side, vertical),
                    clearance(vertical, side),
                    radius,
                    if (i % 2 ==
                        0
                    ) {
                        canvas.left
                    } else {
                        w - canvas.left - canvas.width
                    },
                    if (i < 2) canvas.top else h - canvas.top - canvas.height,
                )
            }
        return ControlInsets(
            base.left + maxOf(points[0].x, points[2].x),
            base.top + maxOf(points[0].y, points[1].y),
            base.right + maxOf(points[1].x, points[3].x),
            base.bottom + maxOf(points[2].y, points[3].y),
            CornerOffsets(base, points),
        )
    }

    fun resolve(
        w: Int,
        h: Int,
        reported: Rect?,
        advisory: Rect?,
    ): Rect {
        val r = canvas(w, h, reported)
        val c = controls(w, h, reported, advisory)
        return Rect(r.left + c.left, r.top + c.top, r.width - c.left - c.right, r.height - c.top - c.bottom)
    }
}

internal data class CornerOffset(
    val x: Int = 0,
    val y: Int = 0,
    val radius: Double = 0.0,
    val croppedX: Int = 0,
    val croppedY: Int = 0,
) {
    fun horizontal(distance: Int): Int {
        val dy = (radius - distance.coerceAtLeast(0) - croppedY).coerceAtLeast(0.0)
        return (ceil(radius - sqrt((radius * radius - dy * dy).coerceAtLeast(0.0))).toInt() - croppedX).coerceAtLeast(0)
    }
}

internal data class CornerOffsets(
    val edges: ControlInsets,
    val delta: List<CornerOffset>,
)

/** Insets local to one control group, in projection pixels. Map tiles and wallpaper keep drawing under the corners. */
internal data class ControlInsets(
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0,
    val arcs: CornerOffsets? = null,
) {
    /** Horizontal clearance over a vertical band. A corner at one end must not lower
     * the whole row. The top and bottom distances exclude the band's own height. */
    fun band(
        above: Int,
        below: Int,
        edge: SlopedEdge? = null,
    ): ControlInsets {
        val base = arcs?.edges ?: this
        val d = arcs?.delta
        val leftEdge = maxOf(base.left, d?.get(0)?.horizontal(above) ?: 0, d?.get(2)?.horizontal(below) ?: 0)
        val rightEdge = maxOf(edge?.rightAt(above) ?: base.right, d?.get(1)?.horizontal(above) ?: 0, d?.get(3)?.horizontal(below) ?: 0)
        return ControlInsets(leftEdge, base.top, rightEdge, base.bottom)
    }

    fun dock(
        bottomBar: Boolean,
        onRight: Boolean,
    ): ControlInsets {
        val base = arcs?.edges ?: this
        val d = arcs?.delta
        if (bottomBar) return ControlInsets(base.left + (d?.get(2)?.x ?: 0), 0, base.right + (d?.get(3)?.x ?: 0), bottom)
        val i = if (onRight) 1 else 0
        return ControlInsets(
            if (onRight) 0 else left,
            base.top + (d?.get(i)?.y ?: 0),
            if (onRight) right else 0,
            base.bottom + (d?.get(i + 2)?.y ?: 0),
        )
    }

    fun within(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        canvasW: Int,
        canvasH: Int,
    ): ControlInsets {
        // A corner can only constrain a pane when it intersects both adjacent edges.
        arcs?.let { (base, delta) ->
            val end = canvasW - x - width
            val below = canvasH - y - height

            fun overlap(
                i: Int,
                dx: Int,
                dy: Int,
            ) = delta[i].takeIf { it.x > dx && it.y > dy } ?: CornerOffset()
            val tl = overlap(0, x - base.left, y - base.top)
            val tr = overlap(1, end - base.right, y - base.top)
            val bl = overlap(2, x - base.left, below - base.bottom)
            val br = overlap(3, end - base.right, below - base.bottom)
            return ControlInsets(
                base.left + maxOf(tl.x, bl.x),
                base.top + maxOf(tl.y, tr.y),
                base.right + maxOf(tr.x, br.x),
                base.bottom + maxOf(bl.y, br.y),
            ).within(x, y, width, height, canvasW, canvasH)
        }
        val l = (left - x).coerceIn(0, width / 2)
        val t = (top - y).coerceIn(0, height / 2)
        val r = (right - (canvasW - x - width)).coerceIn(0, width / 2)
        val b = (bottom - (canvasH - y - height)).coerceIn(0, height / 2)
        return ControlInsets(l, t, r, b)
    }
}

internal fun controlInsets(
    canvas: Rect,
    safe: Rect,
): ControlInsets =
    ControlInsets(
        (safe.left - canvas.left).coerceAtLeast(0),
        (safe.top - canvas.top).coerceAtLeast(0),
        (canvas.left + canvas.width - safe.left - safe.width).coerceAtLeast(0),
        (canvas.top + canvas.height - safe.top - safe.height).coerceAtLeast(0),
    )

/** The A2LL reports a rectangular UI recommendation, not its outline. Estimate only the
 * right shoulder below its top inset, retaining a guard at the bottom of the slope.
 * Coordinates are in encoded pixels, including at non-native resolution. */
internal data class SlopedEdge(
    val top: Int,
    val height: Int,
    val maximum: Int,
) {
    fun rightAt(y: Int): Int {
        val t = ((y - top).toDouble() / (height - top).coerceAtLeast(1)).coerceIn(0.0, 1.0)
        // Quarter ellipse at the shoulder blended with the sloping lower edge.
        val arc = sqrt(t * (2 - t))
        return ceil(maximum * (1.0 - 0.86 * (0.56 * arc + 0.44 * t))).toInt()
    }

    companion object {
        // VisibleArea.advisory already checks GM model, main display and the exact safe area.
        fun from(
            mode: SafetyMode,
            width: Int,
            height: Int,
            reported: Rect?,
            advisory: Rect?,
        ): SlopedEdge? {
            if (mode != SafetyMode.AUTO || advisory == null || reported != null || width <= 0 || height <= 0) return null

            fun matches(
                px: Int,
                ref: Int,
                size: Int,
                native: Int,
            ) = kotlin.math.abs(px - ref.toDouble() * size / native) <= 2.1
            val right = width - advisory.left - advisory.width
            if (!matches(advisory.left, 178, width, 1896) ||
                !matches(right, 374, width, 1896) ||
                !matches(advisory.top, 74, height, 554) ||
                !matches(height - advisory.top - advisory.height, 6, height, 554)
            ) {
                return null
            }
            return SlopedEdge(advisory.top, height, right)
        }
    }
}

/** The label is measured before sizing the icon. Shrink decorative gaps first. */
internal data class CellFit(
    val icon: Int,
    val gap: Int,
    val padding: Int,
)

internal fun fitCell(
    height: Int,
    label: Int,
    wanted: Int,
    gap: Int,
    padding: Int,
): CellFit {
    val free = (height - label).coerceAtLeast(1)
    val spacing = (free - wanted).coerceAtLeast(0)
    val actualGap = minOf(gap, spacing)
    val pad = minOf(padding, (spacing - actualGap) / 2)
    return CellFit(minOf(wanted.coerceAtLeast(1), free - actualGap - pad * 2), actualGap, pad)
}
