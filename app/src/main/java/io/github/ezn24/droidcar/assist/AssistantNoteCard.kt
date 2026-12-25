package io.github.ezn24.droidcar.assist

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import io.github.ezn24.droidcar.render.OverlayCard

/**
 * The round icon beside the assistant's close button that says what it is doing (icons, not words: owner, 2026-12-25).
 * Shape and colour both change, so it reads at a glance and without telling colours apart.
 */
internal object AssistantNoteCard {
    private val icons = HashMap<AssistantNote, Bitmap>()

    fun card(
        note: AssistantNote,
        left: Int,
        right: Int,
        height: Int,
        dockRight: Boolean,
    ): OverlayCard? {
        if (note == AssistantNote.NONE) return null
        val icon = synchronized(icons) { icons.getOrPut(note) { draw(note) } }
        val size = minOf(right - left, height) * 0.135f
        val margin = size * 0.14f
        val x = if (dockRight) right - (margin + size) * 2 else left + margin * 2 + size
        return OverlayCard(icon, x, margin, x + size, margin + size)
    }

    private fun draw(note: AssistantNote): Bitmap =
        Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888).also {
            val canvas = Canvas(it)
            canvas.scale(SIZE / 128f, SIZE / 128f)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val back = background(note)
            paint.color = back
            canvas.drawCircle(64f, 64f, 56f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f
            paint.color = Color.argb(120, 255, 255, 255)
            canvas.drawCircle(64f, 64f, 55f, paint)
            paint.strokeCap = Paint.Cap.ROUND
            paint.color = if (note == AssistantNote.PREPARING) Color.argb(150, 255, 255, 255) else Color.WHITE
            when (note) {
                AssistantNote.ANSWERING -> {
                    bars(canvas, paint)
                }

                AssistantNote.OFFLINE -> {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 7f
                    for (r in listOf(14f, 28f, 42f)) canvas.drawArc(64f - r, 88f - r, 64f + r, 88f + r, 225f, 90f, false, paint)
                    paint.style = Paint.Style.FILL
                    canvas.drawCircle(64f, 88f, 5f, paint)
                }

                AssistantNote.NO_ANSWER -> {
                    canvas.save()
                    canvas.translate(-15f, 0f)
                    microphone(canvas, paint)
                    canvas.restore()
                    paint.strokeWidth = 8f
                    canvas.drawLine(90f, 36f, 90f, 68f, paint)
                    canvas.drawLine(90f, 84f, 90f, 84.1f, paint)
                }

                AssistantNote.THINKING -> {
                    canvas.save()
                    canvas.scale(0.82f, 0.82f, 64f, 40f)
                    microphone(canvas, paint)
                    canvas.restore()
                    paint.style = Paint.Style.FILL
                    for (x in listOf(46f, 64f, 82f)) canvas.drawCircle(x, 99f, 5.5f, paint)
                }

                else -> {
                    microphone(canvas, paint)
                }
            }
            if (note == AssistantNote.HEARING) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 6f
                canvas.drawArc(22f, 32f, 62f, 78f, 125f, 110f, false, paint)
                canvas.drawArc(66f, 32f, 106f, 78f, -55f, 110f, false, paint)
            }
            if (note == AssistantNote.NOT_HEARD || note == AssistantNote.OFFLINE) {
                paint.style = Paint.Style.STROKE
                paint.color = back
                paint.strokeWidth = 18f
                canvas.drawLine(38f, 34f, 90f, 92f, paint)
                paint.color = Color.WHITE
                paint.strokeWidth = 7f
                canvas.drawLine(38f, 34f, 90f, 92f, paint)
            }
        }

    private fun background(note: AssistantNote): Int =
        when (note) {
            AssistantNote.SPEAK -> 0xF00A78E6.toInt()
            AssistantNote.HEARING -> 0xF01E9E46.toInt()
            AssistantNote.THINKING -> 0xF07A4FD0.toInt()
            AssistantNote.NOT_HEARD, AssistantNote.NO_ANSWER -> 0xF0D97706.toInt()
            AssistantNote.OFFLINE -> 0xF0C62828.toInt()
            AssistantNote.ANSWERING -> 0xF0D6408F.toInt()
            AssistantNote.NONE, AssistantNote.PREPARING -> 0xE0141824.toInt()
        }

    private fun microphone(
        canvas: Canvas,
        paint: Paint,
    ) {
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(52f, 28f, 76f, 72f, 12f, 12f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 6f
        canvas.drawArc(42f, 38f, 86f, 84f, 0f, 180f, false, paint)
        canvas.drawLine(64f, 84f, 64f, 95f, paint)
        canvas.drawLine(52f, 95f, 76f, 95f, paint)
    }

    private fun bars(
        canvas: Canvas,
        paint: Paint,
    ) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 8f
        for ((i, half) in listOf(9f, 21f, 30f, 17f, 9f).withIndex()) {
            val x = 34f + i * 15f
            canvas.drawLine(x, 64f - half, x, 64f + half, paint)
        }
    }

    private const val SIZE = 160
}
