package com.androidmocks.studio.model

import kotlin.math.abs

/** Original one-tap angle presets that keep the device centered while changing the orbit pose. */
enum class CameraPosePreset(val label: String, val yawDegrees: Float, val pitchDegrees: Float) {
    FRONT("Front", 0f, 0f),
    HERO("Hero", -26f, 8f),
    LOW_ANGLE("Low angle", -18f, -30f),
    LEFT("Left", -58f, 0f),
    RIGHT("Right", 58f, 0f),
    OVERHEAD("Overhead", 8f, 31f),
    TABLETOP("Tabletop", -12f, 26f),
    BACK("Back", 180f, 0f),
    ;

    fun applyTo(camera: CameraState): CameraState =
        camera.withYaw(yawDegrees).withPitch(pitchDegrees)

    fun matches(camera: CameraState): Boolean =
        abs(shortestAngleDelta(yawDegrees, camera.yawDegrees)) <= 0.5f &&
            abs(camera.pitchDegrees - pitchDegrees) <= 0.5f

    private fun shortestAngleDelta(from: Float, to: Float): Float =
        ((to - from + 180f) % 360f + 360f) % 360f - 180f
}
