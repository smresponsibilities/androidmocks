package com.androidmocks.model

/** Original camera motions; no competitor media, thumbnails or animation assets. */
enum class StudioMotionPreset {
    ORBIT_REVEAL, PUSH_IN;

    fun keyframes(start: CameraRig, device: StudioDevice): List<MotionKeyframe> {
        val end = when (this) {
            ORBIT_REVEAL -> start.orbit(55.0,-10.0)
            PUSH_IN -> start.dolly(.72).let { it.copy(distanceMeters=it.distanceMeters.coerceIn(device.minDistance,2.0)) }
        }
        return listOf(MotionKeyframe(start,500_000,1_500_000),MotionKeyframe(end,500_000,1_000_000))
    }
}
