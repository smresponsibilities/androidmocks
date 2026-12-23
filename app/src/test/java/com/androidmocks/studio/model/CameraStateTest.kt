package com.androidmocks.studio.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraStateTest {
    @Test
    fun orbitControlsAllowAFullTurnAndClampUnsupportedAngles() {
        val camera = CameraState.DEFAULT.withYaw(180f).withPitch(-90f)
        val clamped = camera.withYaw(181f).withPitch(90f)

        assertEquals(180f, camera.yawDegrees, 0f)
        assertEquals(-32f, camera.pitchDegrees, 0f)
        assertEquals(180f, clamped.yawDegrees, 0f)
        assertEquals(32f, clamped.pitchDegrees, 0f)
    }

    @Test
    fun zoomSliderMapsToNearAndFarCameraDistances() {
        assertEquals(CameraState.MAX_DISTANCE, CameraState.DEFAULT.withZoom(0f).distance, 0f)
        assertEquals(CameraState.MIN_DISTANCE, CameraState.DEFAULT.withZoom(1f).distance, 0f)
        assertTrue(CameraState.DEFAULT.withZoom(0.5f).distance in CameraState.MIN_DISTANCE..CameraState.MAX_DISTANCE)
    }
}
