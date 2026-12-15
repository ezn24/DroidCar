package io.github.ezn24.droidcar.assist

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import io.github.ezn24.droidcar.render.OverlayCard

internal object AssistantCancel {
    private val icon by lazy {
        Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).also {
            val canvas = Canvas(it)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.color = Color.argb(224, 20, 24, 36)
            canvas.drawCircle(64f, 64f, 56f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f
            paint.color = Color.argb(120, 255, 255, 255)
            canvas.drawCircle(64f, 64f, 55f, paint)
            paint.color = Color.WHITE
            paint.strokeWidth = 8f
            paint.strokeCap = Paint.Cap.ROUND
            canvas.drawLine(44f, 44f, 84f, 84f, paint)
            canvas.drawLine(84f, 44f, 44f, 84f, paint)
        }
    }

    fun card(
        left: Int,
        right: Int,
        height: Int,
        dockRight: Boolean,
    ): OverlayCard {
        val size = minOf(right - left, height) * 0.135f
        val top = size * 0.14f
        val x = if (dockRight) right - top - size else left + top
        return OverlayCard(icon, x, top, x + size, top + size)
    }
}
