package com.androidmocks.model

import kotlin.math.tan

/** Viewport-sized projections through one shared camera. Distances are in meters. */
object TiledPanoramaFrustum {
    data class Slice internal constructor(
        val left: Double, val right: Double, val bottom: Double, val top: Double,
        val near: Double, val far: Double,
    )

    /** Use exact rational boundaries from the same full frustum, not chained additions. */
    fun slice(index: Int, count: Int, slide: StillSize, verticalFov: Double, near: Double, far: Double): Slice {
        require(count in 2..5 && index in 0 until count)
        require(verticalFov in 15.0..110.0 && near.isFinite() && far.isFinite() && near > 0.0 && far > near)
        val height = near * tan(Math.toRadians(verticalFov / 2))
        val halfWidth = height * (slide.width.toDouble() / slide.height) * count
        require(height.isFinite() && halfWidth.isFinite() && height > 0.0 && halfWidth > 0.0)
        fun boundary(i: Int) = halfWidth * (2.0 * i / count - 1.0)
        val left = boundary(index)
        val right = boundary(index + 1)
        require(left < right)
        return Slice(left, right, -height, height, near, far)
    }
}
