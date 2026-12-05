package com.androidmocks.model

enum class StudioDevice(val assetName: String, val homeDistance: Double, val minDistance: Double) {
    PHONE("phone-high.glb", 0.4, 0.18),
    TABLET("tablet-high.glb", 0.65, 0.30),
    SLAB("slab-high.glb", 0.4, 0.18);
    fun homeRig() = CameraRig(distanceMeters = homeDistance)
}

/** Linear RGB backdrop tint. Gradients interpolate from a dark lower edge to this upper tint. */
enum class StudioBackground(val red: Float, val green: Float, val blue: Float, val gradient: Boolean = false) {
    CHARCOAL(0.10f, 0.12f, 0.16f), IVORY(0.78f, 0.75f, 0.67f), BLUE(0.12f, 0.23f, 0.38f),
    BLACK(0.015f, 0.018f, 0.022f), SAGE(0.28f, 0.40f, 0.34f), SAND(0.56f, 0.42f, 0.30f),
    GRADIENT_SLATE(0.35f,0.43f,0.58f,true), GRADIENT_AMBER(0.80f,0.49f,0.24f,true),
    GRADIENT_MINT(0.35f,0.68f,0.54f,true)
}

fun Scene.withStudioRig(rig: CameraRig): Scene = copy(
    studioRig = rig,
    camera = Camera(rig.position, rig.orientation, rig.verticalFovDegrees, 0.001, 100.0),
)

/** Single dominant directional light, linear RGB and lux. Original studio presets. */
enum class StudioLighting(val x: Float, val y: Float, val z: Float,
    val red: Float, val green: Float, val blue: Float, val lux: Float) {
    NEUTRAL(-0.3f,-0.5f,-1f,1f,1f,1f,100_000f),
    WARM(-0.8f,-0.4f,-0.8f,1f,0.82f,0.65f,85_000f),
    EDGE(0.9f,-0.3f,-0.28f,0.75f,0.87f,1f,120_000f)
}

enum class StudioComposition(val yaw: Double, val pitch: Double, val distanceScale: Double) {
    FRONT(0.0,0.0,1.0), HERO(28.0,-12.0,1.05), SIDE(-48.0,8.0,1.1), DETAIL(18.0,-8.0,0.78);
    fun rig(device: StudioDevice): CameraRig = device.homeRig().orbit(yaw,pitch).let {
        it.copy(distanceMeters = (it.distanceMeters * distanceScale).coerceIn(device.minDistance,2.0))
    }
}
