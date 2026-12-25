package com.androidmocks.studio.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioSettingsTest {
    @Test
    fun editableLightingAndDepthValuesAreClampedToSupportedRanges() {
        val settings = StudioSettings.DEFAULT
            .withLightIntensity(2f)
            .withLightAzimuth(220f)
            .withLightElevation(0f)
            .withFocusDistanceMeters(1f)
            .withBlurAmount(-1f)
            .withBlurRange(9f)

        assertEquals(StudioSettings.MAX_LIGHT_INTENSITY, settings.lightIntensity, 0f)
        assertEquals(StudioSettings.MAX_LIGHT_AZIMUTH_DEGREES, settings.lightAzimuthDegrees, 0f)
        assertEquals(StudioSettings.MIN_LIGHT_ELEVATION_DEGREES, settings.lightElevationDegrees, 0f)
        assertEquals(StudioSettings.MAX_FOCUS_DISTANCE_METERS, settings.focusDistanceMeters, 0f)
        assertEquals(StudioSettings.MIN_BLUR_AMOUNT, settings.blurAmount, 0f)
        assertEquals(StudioSettings.MAX_BLUR_RANGE, settings.blurRange, 0f)
    }

    @Test
    fun backgroundPresetsHaveDistinctDisplayColors() {
        assertNotEquals(BackgroundPreset.GRAPHITE, BackgroundPreset.SOFT_WHITE)
        assertNotEquals(BackgroundPreset.BLUE_STUDIO.red, BackgroundPreset.WARM_STUDIO.red)
    }

    @Test
    fun backgroundPaletteIncludesBoundedSolidGradientAndScenePresets() {
        val presets = BackgroundPreset.values().toList()
        assertEquals(presets.size, presets.map { it.label }.toSet().size)
        assertEquals(4, presets.count { !it.isGradient && !it.isScene })
        val gradients = presets.filter { it.isGradient }
        assertEquals(listOf(BackgroundPreset.MIDNIGHT, BackgroundPreset.AURORA), gradients)
        val scenes = presets.filter { it.isScene }
        assertEquals(listOf(BackgroundPreset.SPOTLIGHT, BackgroundPreset.CYCLORAMA), scenes)
        presets.forEach { preset ->
            listOf(
                preset.red,
                preset.green,
                preset.blue,
                preset.bottomRed,
                preset.bottomGreen,
                preset.bottomBlue,
            ).forEach { channel ->
                assertTrue("$preset channel $channel is out of range", channel.isFinite() && channel in 0f..1f)
            }
        }
        gradients.forEach { preset ->
            assertTrue(preset.red != preset.bottomRed || preset.green != preset.bottomGreen || preset.blue != preset.bottomBlue)
        }
        // Studio scenes read as a lit backdrop: the center must be clearly brighter than the edge.
        scenes.forEach { preset ->
            val center = preset.red + preset.green + preset.blue
            val edge = preset.bottomRed + preset.bottomGreen + preset.bottomBlue
            assertTrue("$preset is not brighter at the center", center > edge + 0.15f)
        }
    }
}
