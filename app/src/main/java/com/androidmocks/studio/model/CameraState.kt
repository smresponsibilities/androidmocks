package com.androidmocks.studio.model

/** Orbit angles are degrees; distance is renderer-world units, not meters. No Android or GL types. */
data class CameraState(
    val yawDegrees: Float = 22f,
    val pitchDegrees: Float = -7f,
    val distance: Float = DEFAULT_DISTANCE,
) {
    val zoom: Float
        get() = ((MAX_DISTANCE - distance) / (MAX_DISTANCE - MIN_DISTANCE)).coerceIn(0f, 1f)

    fun withYaw(value: Float) = copy(yawDegrees = value.coerceIn(-180f, 180f))

    fun withPitch(value: Float) = copy(pitchDegrees = value.coerceIn(-32f, 32f))

    fun withZoom(value: Float) = copy(
        distance = MAX_DISTANCE - value.coerceIn(0f, 1f) * (MAX_DISTANCE - MIN_DISTANCE),
    )

    companion object {
        const val MIN_DISTANCE = 2.8f
        const val MAX_DISTANCE = 4.8f
        const val DEFAULT_DISTANCE = 3.8f
        val DEFAULT = CameraState()
    }
}
