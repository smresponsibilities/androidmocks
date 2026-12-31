package com.androidmocks.app

import android.opengl.Matrix
import com.androidmocks.model.CameraRig
import kotlin.math.abs
import kotlin.math.tan

/** Immutable CPU hit geometry from the same offscreen session as the presented bitmap. */
internal class FixedStageScreenPicker(private val rig:CameraRig,private val aspect:Double,
    private val screens:List<Screen>) {
    internal data class Screen(val slot:FixedStageSlot,val worldToLocal:FloatArray,
        val center:FloatArray,val half:FloatArray)
    fun pick(u:Float,v:Float):FixedStageSlot? {
        if(u !in 0f..1f || v !in 0f..1f) return null
        // The fixed Stage camera looks straight down -Z. This is the analytic
        // inverse of its centered perspective projection; the bitmap has no overscan.
        val t=tan(Math.toRadians(rig.verticalFovDegrees/2))
        val eye=rig.position
        val origin=floatArrayOf(eye.x.toFloat(),eye.y.toFloat(),eye.z.toFloat(),1f)
        val ray=floatArrayOf(((2*u-1)*t*aspect).toFloat(),((1-2*v)*t).toFloat(),-1f,0f)
        val o=FloatArray(4)
        val r=FloatArray(4)
        var best=Float.POSITIVE_INFINITY
        var hit:FixedStageSlot?=null
        for(screen in screens) {
            Matrix.multiplyMV(o,0,screen.worldToLocal,0,origin,0)
            Matrix.multiplyMV(r,0,screen.worldToLocal,0,ray,0)
            if(r[2]>=-1e-6f) continue
            val distance=(screen.center[2]+screen.half[2]-o[2])/r[2]
            if(!distance.isFinite() || distance<=0f || distance>=best) continue
            val x=abs(o[0]+distance*r[0]-screen.center[0])
            val y=abs(o[1]+distance*r[1]-screen.center[1])
            // Refuse the tiny outer rim rather than treating rounded glass corners as hits.
            if(x>=screen.half[0]*0.94f || y>=screen.half[1]*0.96f) continue
            best=distance
            hit=screen.slot
        }
        return hit
    }
}
