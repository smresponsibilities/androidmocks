package com.androidmocks.model

import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** Bounded still export matching the visible viewport aspect. No renderer dependencies. */
data class StillSize(val width: Int, val height: Int) {
    init { require(width in 1..2048 && height in 1..2048) }
    val byteCount: Int get() = width * height * 4

    companion object {
        fun fromViewport(width: Int, height: Int, longEdge: Int = 1440): StillSize {
            require(width > 0 && height > 0 && longEdge in 1..2048)
            val scale = longEdge.toDouble() / maxOf(width, height)
            return StillSize(maxOf(1, (width * scale).roundToInt()), maxOf(1, (height * scale).roundToInt()))
        }
    }
}

/** Filament OpenGL readPixels returns top-down RGBA; Android setPixels takes straight ARGB. */
object StillPixels {
    fun rowToStraightArgb(rgba: ByteBuffer, size: StillSize, y: Int, row: IntArray) {
        require(y in 0 until size.height && row.size >= size.width && rgba.limit() >= size.byteCount)
        var i = y * size.width * 4
        for (x in 0 until size.width) {
            val r = rgba.get(i++).toInt() and 255
            val g = rgba.get(i++).toInt() and 255
            val b = rgba.get(i++).toInt() and 255
            val a = rgba.get(i++).toInt() and 255
            fun straight(c: Int): Int = if (a == 0) 0 else ((c * 255 + a / 2) / a).coerceAtMost(255)
            row[x] = (a shl 24) or (straight(r) shl 16) or (straight(g) shl 8) or straight(b)
        }
    }
}
