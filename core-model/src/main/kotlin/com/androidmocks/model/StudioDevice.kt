package com.androidmocks.model

enum class StudioDevice(val assetName: String, val homeDistance: Double, val minDistance: Double) {
    PHONE("phone-high.glb", 0.4, 0.18),
    TABLET("tablet-high.glb", 0.65, 0.30),
    SLAB("slab-high.glb", 0.4, 0.18);
    fun homeRig() = CameraRig(distanceMeters = homeDistance)
}

enum class StudioBackground(val red: Float, val green: Float, val blue: Float) {
    CHARCOAL(0.10f, 0.12f, 0.16f), IVORY(0.78f, 0.75f, 0.67f), BLUE(0.12f, 0.23f, 0.38f)
}

fun Scene.withStudioRig(rig: CameraRig): Scene = copy(
    studioRig = rig,
    camera = Camera(rig.position, rig.orientation, rig.verticalFovDegrees, 0.001, 100.0),
)
