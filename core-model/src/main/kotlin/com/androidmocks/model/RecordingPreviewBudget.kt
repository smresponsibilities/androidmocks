package com.androidmocks.model

import kotlin.math.sqrt

/** Retained preview pixel budget, excluding the codec and one transient buffer.
 * Fit rotated/cropped source dimensions without upscaling or trading away timestamps. */
object RecordingPreviewBudget {
    const val MAX_BYTES = 27L*1024*1024
    private const val LONG_EDGE = 384

    fun size(width: Int,height: Int,count: Int): CanvasSize {
        require(width in 1..4096 && height in 1..4096 && count in 2..RecordingSamples.MAX_LOOP_FRAMES)
        val pixelBudget = MAX_BYTES/4/count
        val scale = minOf(1.0,LONG_EDGE.toDouble()/maxOf(width,height),
            sqrt(pixelBudget.toDouble()/(width.toLong()*height)))
        val result = CanvasSize((width*scale).toInt().coerceAtLeast(1),(height*scale).toInt().coerceAtLeast(1))
        check(result.width.toLong()*result.height<=pixelBudget)
        return result
    }
}
