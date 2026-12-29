package com.androidmocks.model

import kotlin.math.*

/** Unwrap incremental touch angles, ignore initial wobble, and hold a magnetic snap
 * until the user's unsnapped angle leaves a wider release radius. Owner-thread only. */
class StudioTwist {
    data class Step(val roll: Double, val snapped: Boolean)
    private var accumulated = 0.0
    private var activated = false
    private var latch: Double? = null
    fun reset() { accumulated = 0.0; activated = false; latch = null }
    fun step(deltaDegrees: Double, currentBank: Double?): Step {
        require(deltaDegrees.isFinite())
        val delta = wrap(deltaDegrees)
        if (!activated) {
            accumulated += delta
            if (abs(accumulated) < 6.0) return Step(0.0,false)
            activated = true
            accumulated -= sign(accumulated)*6.0
        } else accumulated += delta
        if(currentBank == null) {
            val applied = accumulated
            accumulated = 0.0; latch = null
            return Step(applied,false)
        }
        val proposed = wrap(currentBank+accumulated)
        val previous = latch
        if(previous != null && abs(wrap(proposed-previous)) <= 4.0) return Step(wrap(previous-currentBank),false)
        latch = null
        val nearest = listOf(-90.0,0.0,90.0).minBy { abs(wrap(proposed-it)) }
        if(abs(wrap(proposed-nearest)) <= 2.0 && previous == null) {
            latch = nearest
            accumulated = wrap(proposed-nearest)
            return Step(wrap(nearest-currentBank),abs(wrap(nearest-currentBank))>1e-8)
        }
        val applied = accumulated
        accumulated = 0.0
        return Step(applied,false)
    }
    companion object {
        fun wrap(angle: Double): Double = ((angle+180.0)%360.0+360.0)%360.0-180.0
        fun delta(ax: Float, ay: Float, bx: Float, by: Float): Double =
            wrap(Math.toDegrees(atan2(by.toDouble(),bx.toDouble())-atan2(ay.toDouble(),ax.toDouble())))
        /** Bank about the view direction relative to world up. Undefined near the poles. */
        fun bank(rig: CameraRig, minProjection: Double = .05): Double? {
            val t = Vec3(0.0,0.0,0.0)
            val y = rig.cameraSpace(Vec3(t.x,t.y+1,t.z))
            val center = rig.cameraSpace(t)
            val x = y.x-center.x
            val up = y.y-center.y
            if(hypot(x,up)<minProjection) return null
            return Math.toDegrees(atan2(x,up))
        }
    }
}
