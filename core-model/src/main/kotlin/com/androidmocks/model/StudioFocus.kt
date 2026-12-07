package com.androidmocks.model

/** Artistic aperture equivalents at unchanged exposure (Filament CoC scale). */
enum class StudioFocus(val cocScale: Float) {
    OFF(1f), SUBTLE(4f), PORTRAIT(10f);

    /** Candidate artistic calibration, preserving legacy 45-degree scenes. */
    fun scaleFor(rig: CameraRig): Float = if (this == OFF) cocScale else
        (cocScale * kotlin.math.tan(Math.toRadians(rig.verticalFovDegrees.coerceIn(28.0,45.0)/2)) /
            kotlin.math.tan(Math.toRadians(45.0/2))).toFloat()

    /** Avoid small-frame post-process mip chains; native renderer still owns final blur. */
    fun enabledFor(width: Int, height: Int): Boolean =
        this != OFF && minOf(width,height) >= 64

    /** Transparent still export must preserve the matte. Native DOF currently fails
     * this contract on both tested Android API levels. No alpha reconstruction. */
    fun enabledForStill(width: Int,height: Int,transparent: Boolean): Boolean =
        !transparent && enabledFor(width,height)

    /** Screen-center focal plane, with optional user distance; never behind the thin lens. */
    fun screenDistanceMeters(rig:CameraRig,center:Vec3,manual:Double?,focalLengthMeters:Double):Float {
        require(manual==null || manual in .05..3.0)
        require(focalLengthMeters.isFinite() && focalLengthMeters>0.0 && focalLengthMeters<=10.0)
        val distance=manual ?: (-rig.cameraSpace(center).z).coerceAtLeast(.001)
        return maxOf(distance,focalLengthMeters+maxOf(.01,focalLengthMeters*.05)).toFloat()
    }

    /** Focus the orbit target. Ensure the thin-lens denominator stays positive even at narrow FOV. */
    fun distanceMeters(rig: CameraRig, focalLengthMeters: Double): Float {
        require(focalLengthMeters.isFinite() && focalLengthMeters > 0.0 && focalLengthMeters <= 10.0)
        return maxOf(rig.distanceMeters, focalLengthMeters + maxOf(.01,focalLengthMeters*.05)).toFloat()
    }
}
