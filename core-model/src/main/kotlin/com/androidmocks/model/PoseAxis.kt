package com.androidmocks.model

import kotlin.math.*

/** Explicit numeric camera edits only. Continuous orbit remains quaternion-based.
 * Near a pole yaw/bank are not unique; a numeric pitch edit chooses a canonical meridian. */
enum class PoseAxis {
    YAW, PITCH, ROLL, ZOOM;
    fun range(device: StudioDevice, rig: CameraRig): ClosedFloatingPointRange<Double> = when(this) {
        YAW,ROLL -> -180.0..180.0
        PITCH -> -89.0..89.0
        ZOOM -> (100*device.homeDistance/StudioDevice.MAX_DISTANCE)..(100*device.homeDistance/device.minimumFor(rig))
    }
    fun value(rig: CameraRig,device: StudioDevice): Double {
        val p=rig.position; val t=rig.target
        return when(this) {
            YAW -> Math.toDegrees(atan2(p.x-t.x,p.z-t.z))
            PITCH -> Math.toDegrees(asin(((p.y-t.y)/rig.distanceMeters).coerceIn(-1.0,1.0)))
            ROLL -> StudioTwist.bank(rig,.00001) ?: 0.0
            ZOOM -> 100*device.homeDistance/rig.distanceMeters
        }
    }
    fun adjust(rig: CameraRig, requested: Double,device: StudioDevice): CameraRig {
        require(requested.isFinite())
        val v=requested.coerceIn(range(device,rig))
        return when(this) {
            YAW -> rig.orbit(StudioTwist.wrap(v-value(rig,device)),0.0)
            PITCH -> {
                val bank=StudioTwist.bank(rig,.00001)
                if(bank==null) rig.copy(orientation=Rotation.Identity).orbit(YAW.value(rig,device),-v)
                else rig.roll(-bank).orbit(0.0,value(rig,device)-v).roll(bank)
            }
            ROLL -> rig.roll(StudioTwist.wrap(v-value(rig,device)))
            ZOOM -> device.bound(rig.copy(distanceMeters=100*device.homeDistance/v))
        }
    }
}
