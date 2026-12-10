package io.github.ezn24.droidcar.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.view.View

/**
 * A 2x2 px stamp in the desktop's top-left corner (under the dock on the full-width desktop display) carrying the
 * dashboard slide fraction of the very frame it is drawn in: red = high byte, green = low byte of fraction x 65535,
 * blue = [SIGNATURE]. The compositor reads it from the desktop frame it shows and places the map card with that value,
 * so the map card and the music card come from the same frame. Matching the fraction to the frame by time left the
 * gap between them changing while a finger dragged the dashboard back and forth (user reports 2026-12-10).
 */
class SlideMarkerView(
    context: Context,
) : View(context) {
    private var fraction = 0f

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setFraction(value: Float) {
        val v = value.coerceIn(0f, 1f)
        if (v == fraction) return
        fraction = v
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val code = (fraction * 65535f + 0.5f).toInt().coerceIn(0, 65535)
        canvas.drawColor(Color.argb(255, code shr 8, code and 0xFF, SIGNATURE))
    }

    companion object {
        const val SIGNATURE = 0x5A
        const val SIZE_PX = 2
    }
}
