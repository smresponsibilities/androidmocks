package com.androidmocks.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SceneTest {
    @Test fun defaultCanvas() {
        assertEquals(0.75, Scene().canvas.aspectRatio, 1e-12)
        assertEquals(0L, Scene().durationUs)
    }
    @Test(expected = IllegalArgumentException::class)
    fun rejectsZeroWidth() { CanvasSize(0, 1440) }
    @Test(expected = IllegalArgumentException::class)
    fun rejectsExcessiveDimensions() { CanvasSize(8193, 1) }
    @Test(expected = IllegalArgumentException::class)
    fun rejectsNanVector() { Vec3(Double.NaN, 0.0, 0.0) }
    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonUnitRotation() { Rotation(0.0, 0.0, 0.0, 0.0) }
    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidClipping() { Camera(nearMeters = 2.0, farMeters = 1.0) }
    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidFov() { Camera(verticalFovDegrees = Double.POSITIVE_INFINITY) }
    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegativeDuration() { Scene(durationUs = -1L) }
    @Test fun immutableCopy() {
        val original = Scene()
        val edited = original.copy(canvas = CanvasSize(1920, 1080))
        assertEquals(1080, original.canvas.width)
        assertEquals(1920, edited.canvas.width)
    }
}
