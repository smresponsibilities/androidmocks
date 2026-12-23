package com.androidmocks.studio.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF

/** A deliberately labeled, synthetic image for checking screen orientation and UV mapping. */
object UvFixture {
    const val WIDTH = 512
    const val HEIGHT = 1024

    private const val COLOR_A = 0xFFDB6A52.toInt()
    private const val COLOR_B = 0xFF326D9A.toInt()
    private const val COLOR_C = 0xFF347A68.toInt()
    private const val COLOR_D = 0xFF7352A0.toInt()

    fun create(): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xFF10141C.toInt())
        val quadrantPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val halfWidth = WIDTH / 2f
        val halfHeight = HEIGHT / 2f
        val labels = listOf(
            Triple(RectF(0f, 0f, halfWidth, halfHeight), COLOR_A, "A  TOP LEFT"),
            Triple(RectF(halfWidth, 0f, WIDTH.toFloat(), halfHeight), COLOR_B, "B  TOP RIGHT"),
            Triple(RectF(0f, halfHeight, halfWidth, HEIGHT.toFloat()), COLOR_C, "C  BOTTOM LEFT"),
            Triple(RectF(halfWidth, halfHeight, WIDTH.toFloat(), HEIGHT.toFloat()), COLOR_D, "D  BOTTOM RIGHT"),
        )

        labels.forEach { (bounds, color, label) ->
            quadrantPaint.color = color
            canvas.drawRect(bounds, quadrantPaint)
            quadrantPaint.color = 0xFFFFFFFF.toInt()
            quadrantPaint.textAlign = Paint.Align.CENTER
            quadrantPaint.textSize = 24f
            quadrantPaint.typeface = android.graphics.Typeface.create(
                android.graphics.Typeface.DEFAULT,
                android.graphics.Typeface.BOLD,
            )
            canvas.drawText(label, bounds.centerX(), bounds.centerY(), quadrantPaint)
        }

        quadrantPaint.color = 0xFF10141C.toInt()
        canvas.drawRoundRect(RectF(118f, 476f, 394f, 548f), 20f, 20f, quadrantPaint)
        quadrantPaint.color = 0xFFFFFFFF.toInt()
        quadrantPaint.textSize = 27f
        canvas.drawText("UV TEST", WIDTH / 2f, 520f, quadrantPaint)
        return bitmap
    }
}
