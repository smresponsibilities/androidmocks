package com.androidmocks.model

enum class StudioDevice(val assetName: String, val legacyHomeDistance: Double,
    val legacyMinDistance: Double, val boundingRadius: Double, val screenAspect: Double) {
    PHONE("phone-high.glb", 0.4, 0.18, 0.09, .0684/.1484),
    TABLET("tablet-high.glb", 0.65, 0.30, 0.16, .166/.234),
    SLAB("slab-high.glb", 0.4, 0.18, 0.09, .074/.138);

    companion object {
        const val MAX_DISTANCE = 3.0
        const val HOME_FOV = 28.0
        private const val LEGACY_FOV = 45.0
        private fun halfAngleTangent(fov: Double) = kotlin.math.tan(Math.toRadians(fov/2))
    }

    val homeDistance: Double get() = legacyHomeDistance * halfAngleTangent(LEGACY_FOV) / halfAngleTangent(HOME_FOV)
    val minDistance: Double get() = minimumFor(HOME_FOV)
    private fun minimumFor(fov: Double): Double = (legacyMinDistance * halfAngleTangent(LEGACY_FOV) /
        halfAngleTangent(fov.coerceIn(HOME_FOV,LEGACY_FOV)))
    fun minimumFor(rig: CameraRig): Double = minimumFor(rig.verticalFovDegrees)
    fun bound(rig: CameraRig): CameraRig = rig.copy(distanceMeters = rig.distanceMeters.coerceIn(minimumFor(rig),MAX_DISTANCE))
    fun homeRig() = CameraRig(distanceMeters = homeDistance, verticalFovDegrees = HOME_FOV)

    /** All model geometry fits this sphere. Pan may move the origin relative to orbit target. */
    fun clipping(rig: CameraRig, gradient: Boolean): Pair<Double,Double> {
        val depth = -rig.cameraSpace(Vec3(0.0,0.0,0.0)).z
        val closest = depth - boundingRadius - .02
        val near = (if (closest >= .02) closest else .001).let { if (gradient) minOf(it,7.9) else it }
        val far = maxOf(near + .1, depth + boundingRadius + .02, if (gradient) 12.0 else 2.5)
        return near to far
    }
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

/** Keep a deliberately selected motion camera attached to its converted keyframe.
 * A standalone still or unmatched camera keeps the normal model-home behavior. */
fun Scene.changeStudioDevice(target:StudioDevice,selectedMotionIndex:Int):Scene {
    if (device==target) return this
    val selected=motion?.keyframes?.getOrNull(selectedMotionIndex)?.rig
    val converted=motion?.forDevice(target)
    val view=if(selected!=null && selected==studioRig)
        converted?.keyframes?.getOrNull(selectedMotionIndex)?.rig else null
    return copy(device=target,motion=converted).withStudioRig(view ?: target.homeRig())
}

/** Single dominant directional light, linear RGB and lux. Original studio presets. */
enum class StudioLighting(val x: Float, val y: Float, val z: Float,
    val red: Float, val green: Float, val blue: Float, val lux: Float) {
    NEUTRAL(-0.3f,-0.5f,-1f,1f,1f,1f,100_000f),
    WARM(-0.8f,-0.4f,-0.8f,1f,0.82f,0.65f,85_000f),
    EDGE(0.9f,-0.3f,-0.28f,0.75f,0.87f,1f,120_000f),
    REAR(-0.45f,-0.35f,1f,1f,0.96f,0.90f,105_000f)
}

enum class StudioComposition(val yaw: Double, val pitch: Double, val distanceScale: Double) {
    FRONT(0.0,0.0,1.0), HERO(28.0,-12.0,1.05), SIDE(-48.0,8.0,1.1), DETAIL(18.0,-8.0,0.78);
    fun rig(device: StudioDevice): CameraRig = device.homeRig().orbit(yaw,pitch).let {
        device.bound(it.dolly(distanceScale))
    }
}
