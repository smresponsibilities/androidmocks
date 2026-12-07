package com.androidmocks.model

import kotlin.math.*

/** Direction toward the light in world coordinates, integer degrees.
 * Persisted independently from the preset's color and intensity.
 */
data class LightAim(val azimuth:Int,val elevation:Int) {
    init { require(azimuth in 0..359 && elevation in -15..75) }
    fun ray():Vec3 {
        val a=Math.toRadians(azimuth.toDouble())
        val e=Math.toRadians(elevation.toDouble())
        return Vec3(-sin(a)*cos(e),-sin(e),-cos(a)*cos(e))
    }
    fun withAzimuth(value:Int)=copy(azimuth=Math.floorMod(value,360))
    companion object {
        fun fromPreset(preset:StudioLighting):LightAim {
            val az=Math.toDegrees(atan2(-preset.x.toDouble(),-preset.z.toDouble())).roundToInt()
            val el=Math.toDegrees(atan2(-preset.y.toDouble(),hypot(preset.x.toDouble(),preset.z.toDouble()))).roundToInt()
            return LightAim(Math.floorMod(az,360),el.coerceIn(-15,75))
        }
    }
}
