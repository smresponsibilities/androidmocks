package com.androidmocks.model

/** Artistic aperture equivalents at unchanged exposure (Filament CoC scale). */
enum class StudioFocus(val cocScale: Float) {
    OFF(1f), SUBTLE(4f), PORTRAIT(10f);

    /** Avoid small-frame post-process mip chains; native renderer still owns final blur. */
    fun enabledFor(width: Int, height: Int): Boolean =
        this != OFF && minOf(width,height) >= 64

    /** Transparent still export must preserve the matte. Native DOF currently fails
     * this contract on both tested Android API levels. No alpha reconstruction. */
    fun enabledForStill(width: Int,height: Int,transparent: Boolean): Boolean =
        !transparent && enabledFor(width,height)

    /** Focus the orbit target. Ensure the thin-lens denominator stays positive even at narrow FOV. */
    fun distanceMeters(rig: CameraRig, focalLengthMeters: Double): Float {
        require(focalLengthMeters.isFinite() && focalLengthMeters > 0.0 && focalLengthMeters <= 10.0)
        return maxOf(rig.distanceMeters, focalLengthMeters + maxOf(.01,focalLengthMeters*.05)).toFloat()
    }
}
