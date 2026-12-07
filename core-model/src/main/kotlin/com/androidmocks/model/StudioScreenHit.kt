package com.androidmocks.model

import kotlin.math.*

/** Hit the actual rounded screen mesh, not the entire viewport or device AABB.
 * Dimensions mirror scripts/generate_generic_devices.py; +Z is the screen face.
 */
object StudioScreenHit {
    fun contains(rig:CameraRig,device:StudioDevice,canvas:CanvasSize,x:Double,y:Double):Boolean {
        if(!x.isFinite() || !y.isFinite() || x !in 0.0..canvas.width.toDouble() || y !in 0.0..canvas.height.toDouble()) return false
        val (w,h,depth,radius)=when(device) {
            StudioDevice.PHONE -> doubleArrayOf(.0746,.1598,.00425,.003)
            StudioDevice.TABLET -> doubleArrayOf(.1664,.2344,.00305,.0072)
            StudioDevice.SLAB -> doubleArrayOf(.0686,.1494,.00440,.0088)
        }
        if(rig.position.z<=depth) return false
        val polygon=buildList {
            val centers=listOf(Triple(w/2-radius,h/2-radius,0),Triple(-w/2+radius,h/2-radius,90),
                Triple(-w/2+radius,-h/2+radius,180),Triple(w/2-radius,-h/2+radius,270))
            for((cx,cy,start) in centers) for(i in 0..8) {
                val angle=Math.toRadians(start+90.0*i/8)
                val point=rig.project(Vec3(cx+radius*cos(angle),cy+radius*sin(angle),depth),canvas) ?: return false
                add(point)
            }
        }
        val nx=2*x/canvas.width-1;val ny=1-2*y/canvas.height
        var sign=0
        for(i in polygon.indices) {
            val a=polygon[i];val b=polygon[(i+1)%polygon.size]
            val cross=(b.x-a.x)*(ny-a.y)-(b.y-a.y)*(nx-a.x)
            if(abs(cross)<1e-10) continue
            val next=if(cross>0)1 else -1
            if(sign!=0 && sign!=next)return false
            sign=next
        }
        return sign!=0
    }
}

/** A single short pointer gesture, permanently disqualified by multitouch,
 * slop crossing, or time expiry; a return to the starting point is not a tap. */
class ScreenImportTap(private val slop:Double,private val maxMs:Long=220) {
    init {require(slop>0 && slop.isFinite() && maxMs>0)}
    private var armed=false
    private var x=0.0
    private var y=0.0
    private var start=0L
    fun down(x:Double,y:Double,time:Long,hit:Boolean) {this.x=x;this.y=y;start=time;armed=hit}
    fun move(x:Double,y:Double,time:Long):Boolean {
        if(!x.isFinite() || !y.isFinite() || hypot(x-this.x,y-this.y)>=slop || time-start !in 0 until maxMs) armed=false
        return armed
    }
    fun up(x:Double,y:Double,time:Long,hit:Boolean):Boolean {
        val result=move(x,y,time) && hit
        armed=false
        return result
    }
    fun cancel(){armed=false}
}
