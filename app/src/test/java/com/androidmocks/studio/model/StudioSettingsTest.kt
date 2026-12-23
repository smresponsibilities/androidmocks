package com.androidmocks.studio.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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

        assertEquals(StudioSettings.MAX_LIGHT_INTENSITY, settings.lightIntensity, 0f)
        assertEquals(StudioSettings.MAX_LIGHT_AZIMUTH_DEGREES, settings.lightAzimuthDegrees, 0f)
        assertEquals(StudioSettings.MIN_LIGHT_ELEVATION_DEGREES, settings.lightElevationDegrees, 0f)
        assertEquals(StudioSettings.MAX_FOCUS_DISTANCE_METERS, settings.focusDistanceMeters, 0f)
        assertEquals(StudioSettings.MIN_BLUR_AMOUNT, settings.blurAmount, 0f)
    }

    @Test
    fun backgroundPresetsHaveDistinctDisplayColors() {
        assertNotEquals(BackgroundPreset.GRAPHITE, BackgroundPreset.SOFT_WHITE)
        assertNotEquals(BackgroundPreset.BLUE_STUDIO.red, BackgroundPreset.WARM_STUDIO.red)
    }
}
