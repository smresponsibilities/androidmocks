package com.androidmocks.studio.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun backPresetMatchesEquivalentYawValuesAcrossTheWraparound() {
        val levelCamera = CameraState.DEFAULT.withPitch(0f)
        assertTrue(CameraPosePreset.BACK.matches(levelCamera.withYaw(-180f)))
        assertTrue(CameraPosePreset.BACK.matches(levelCamera.withYaw(-179.75f)))
        assertFalse(CameraPosePreset.BACK.matches(levelCamera.withYaw(-179f)))
    }

    @Test
    fun namedPosePresetsProduceValidDistinctCamerasAndPreserveZoom() {
        val poses = CameraPosePreset.values().toList()
        assertTrue(poses.size >= 5)
        assertEquals(poses.size, poses.map { it.label }.toSet().size)
        val base = CameraState.DEFAULT.withZoom(0.4f)
        poses.forEach { preset ->
            val camera = preset.applyTo(base)
            assertEquals(preset.yawDegrees, camera.yawDegrees, 0f)
            assertEquals(preset.pitchDegrees, camera.pitchDegrees, 0f)
            assertEquals(base.distance, camera.distance, 0f)
            assertTrue(preset.matches(camera))
            assertTrue(camera.yawDegrees in -180f..180f && camera.pitchDegrees in -32f..32f)
        }
        assertTrue(CameraPosePreset.FRONT.matches(CameraState.DEFAULT.withYaw(0f).withPitch(0f)))
    }
}
