package com.androidmocks.studio.model

/** Output RGB values are normalized to 0..1 and interpreted as display-space colors. */
enum class BackgroundStyle {
    /** One flat color; top equals bottom. */
    SOLID,

    /** Two-stop vertical gradient from top to bottom. */
    VERTICAL,

    /** Synthetic studio scene: bright center falling off to the edges (radial vignette). */
    SCENE,
}

enum class BackgroundPreset(
    val label: String,
    val style: BackgroundStyle,
    val red: Float,
    val green: Float,
    val blue: Float,
    val bottomRed: Float,
    val bottomGreen: Float,
    val bottomBlue: Float,
) {
    GRAPHITE("Graphite", BackgroundStyle.SOLID, 0.035f, 0.045f, 0.065f, 0.035f, 0.045f, 0.065f),
    BLUE_STUDIO("Blue", BackgroundStyle.SOLID, 0.055f, 0.11f, 0.19f, 0.055f, 0.11f, 0.19f),
    WARM_STUDIO("Warm", BackgroundStyle.SOLID, 0.24f, 0.19f, 0.16f, 0.24f, 0.19f, 0.16f),
    SOFT_WHITE("Soft white", BackgroundStyle.SOLID, 0.82f, 0.83f, 0.85f, 0.82f, 0.83f, 0.85f),
    MIDNIGHT("Midnight", BackgroundStyle.VERTICAL, 0.12f, 0.18f, 0.34f, 0.02f, 0.035f, 0.08f),
    AURORA("Aurora", BackgroundStyle.VERTICAL, 0.07f, 0.27f, 0.24f, 0.035f, 0.065f, 0.14f),
    SPOTLIGHT("Spotlight", BackgroundStyle.SCENE, 0.34f, 0.31f, 0.27f, 0.05f, 0.05f, 0.06f),
    CYCLORAMA("Cyclorama", BackgroundStyle.SCENE, 0.55f, 0.56f, 0.58f, 0.10f, 0.11f, 0.13f),
    ;

    val isGradient: Boolean
        get() = style == BackgroundStyle.VERTICAL

    val isScene: Boolean
        get() = style == BackgroundStyle.SCENE
}

/** Pure renderer settings; angles are degrees, focus distance is meters, blur amount is UV/meter. */
data class StudioSettings(
    val background: BackgroundPreset = BackgroundPreset.GRAPHITE,
    val lightIntensity: Float = DEFAULT_LIGHT_INTENSITY,
    val lightAzimuthDegrees: Float = DEFAULT_LIGHT_AZIMUTH_DEGREES,
    val lightElevationDegrees: Float = DEFAULT_LIGHT_ELEVATION_DEGREES,
    val focusDistanceMeters: Float = DEFAULT_FOCUS_DISTANCE_METERS,
    val blurAmount: Float = DEFAULT_BLUR_AMOUNT,
    val blurRange: Float = DEFAULT_BLUR_RANGE,
) {
    fun withLightIntensity(value: Float) = copy(
        lightIntensity = value.coerceIn(MIN_LIGHT_INTENSITY, MAX_LIGHT_INTENSITY),
    )

    fun withLightAzimuth(value: Float) = copy(
        lightAzimuthDegrees = value.coerceIn(MIN_LIGHT_AZIMUTH_DEGREES, MAX_LIGHT_AZIMUTH_DEGREES),
    )

    fun withLightElevation(value: Float) = copy(
        lightElevationDegrees = value.coerceIn(MIN_LIGHT_ELEVATION_DEGREES, MAX_LIGHT_ELEVATION_DEGREES),
    )

    fun withFocusDistanceMeters(value: Float) = copy(
        focusDistanceMeters = value.coerceIn(MIN_FOCUS_DISTANCE_METERS, MAX_FOCUS_DISTANCE_METERS),
    )

    fun withBlurAmount(value: Float) = copy(
        blurAmount = value.coerceIn(MIN_BLUR_AMOUNT, MAX_BLUR_AMOUNT),
    )

    /**
     * In-focus range around the focal plane, in meters. Larger values keep more of the scene sharp
     * before the depth blur ramps up; 1 keeps the historical ramp unchanged.
     */
    fun withBlurRange(value: Float) = copy(
        blurRange = value.coerceIn(MIN_BLUR_RANGE, MAX_BLUR_RANGE),
    )

    companion object {
        const val MIN_LIGHT_INTENSITY = 0f
        const val MAX_LIGHT_INTENSITY = 1.5f
        const val MIN_LIGHT_AZIMUTH_DEGREES = -180f
        const val MAX_LIGHT_AZIMUTH_DEGREES = 180f
        const val MIN_LIGHT_ELEVATION_DEGREES = 5f
        const val MAX_LIGHT_ELEVATION_DEGREES = 85f
        const val MIN_FOCUS_DISTANCE_METERS = 0.15f
        const val MAX_FOCUS_DISTANCE_METERS = 0.75f
        const val MIN_BLUR_AMOUNT = 0f
        const val MAX_BLUR_AMOUNT = 0.5f
        const val MIN_BLUR_RANGE = 0.3f
        const val MAX_BLUR_RANGE = 3f
        const val DEFAULT_LIGHT_INTENSITY = 0.9f
        const val DEFAULT_LIGHT_AZIMUTH_DEGREES = -20f
        const val DEFAULT_LIGHT_ELEVATION_DEGREES = 35f
        const val DEFAULT_FOCUS_DISTANCE_METERS = 0.38f
        const val DEFAULT_BLUR_AMOUNT = 0.3f
        const val DEFAULT_BLUR_RANGE = 1f

        val DEFAULT = StudioSettings()
    }
}
