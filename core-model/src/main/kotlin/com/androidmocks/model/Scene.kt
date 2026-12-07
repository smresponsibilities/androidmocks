package com.androidmocks.model

/** Right-handed world coordinates in meters; angles in degrees. */
data class Vec3(val x: Double, val y: Double, val z: Double) {
    init { require(x.isFinite() && y.isFinite() && z.isFinite()) }
}

data class CanvasSize(val width: Int, val height: Int) {
    init { require(width in 1..8192 && height in 1..8192) }
    val aspectRatio: Double get() = width.toDouble() / height
}

/** Unit quaternion in xyzw order. Reject invalid data rather than silently normalizing it. */
data class Rotation(val x: Double, val y: Double, val z: Double, val w: Double) {
    init {
        require(listOf(x, y, z, w).all { it.isFinite() })
        require(kotlin.math.abs(x*x + y*y + z*z + w*w - 1.0) <= 1e-6)
    }
    companion object { val Identity = Rotation(0.0, 0.0, 0.0, 1.0) }
}

data class Camera(
    val position: Vec3 = Vec3(0.0, 0.0, 0.4),
    val rotation: Rotation = Rotation.Identity,
    val verticalFovDegrees: Double = 45.0,
    val nearMeters: Double = 0.01,
    val farMeters: Double = 10.0,
) {
    init {
        require(verticalFovDegrees in 1.0..179.0)
        require(nearMeters.isFinite() && nearMeters > 0)
        require(farMeters.isFinite() && farMeters > nearMeters)
    }
}

/** A minimal immutable scene contract, not a renderer or persisted format yet. */
data class Scene(
    val canvas: CanvasSize = CanvasSize(1080, 1440),
    val camera: Camera = Camera(),
    val durationUs: Long = 0,
    val studioRig: CameraRig? = null,
    val device: StudioDevice = StudioDevice.PHONE,
    val background: StudioBackground = StudioBackground.CHARCOAL,
    val lighting: StudioLighting = StudioLighting.NEUTRAL,
    val contactShadows: Boolean = false,
    val focus: StudioFocus = StudioFocus.OFF,
    val motion: MotionTimeline? = null,
    val finish: StudioFinish = StudioFinish.TITANIUM,
    val customBackgroundRgb: Int? = null,
    val glare: StudioGlare = StudioGlare.OFF,
    val lightAim: LightAim? = null,
    val shadowPlacement: ShadowPlacement = ShadowPlacement.AUTO,
    val focusDistanceMeters: Double? = null,
) {
    init {
        require(durationUs >= 0)
        require(focusDistanceMeters==null || focusDistanceMeters in .05..3.0)
        require(customBackgroundRgb == null || (customBackgroundRgb in 0..0xffffff && (background == StudioBackground.CHARCOAL || background == StudioBackground.GRADIENT_SLATE)))
    }
}

/** AUTO combines floor and shallow ambient shadow; explicit modes isolate each matte. */
enum class ShadowPlacement { AUTO, FLOOR, BEHIND }
