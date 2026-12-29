package com.androidmocks.model

import kotlin.math.abs

class StudioCropTest {
    @org.junit.Test fun projectionMatchesCenteredCrop() {
    var assertions = 0
    fun checkThat(b: Boolean) { check(b); assertions++ }
    fun close(a: Double,b: Double) = checkThat(abs(a-b)<1e-9)
    val zero=CameraRig()
    val rolled=zero.roll(90.0)
    close(rolled.up.x,-1.0); close(rolled.up.y,0.0); close(rolled.up.z,0.0)
    close(rolled.position.x,zero.position.x); close(rolled.position.y,zero.position.y); close(rolled.position.z,zero.position.z)
    checkThat(runCatching { zero.roll(Double.NaN) }.isFailure)
    val points=listOf(Vec3(.02,.03,.004),Vec3(-.031,.025,-.005),Vec3(0.0,0.0,0.0))
    for(device in StudioDevice.entries) for(yaw in listOf(0.0,28.0,90.0,180.0)) {
        val rig=device.homeRig().orbit(yaw,-12.0).pan(.015,-.02)
        for(degrees in listOf(-90.0,0.0,15.0,90.0,360.0)) {
            val r=rig.roll(degrees)
            close(r.position.x,rig.position.x); close(r.position.y,rig.position.y); close(r.position.z,rig.position.z)
            checkThat(r.target==rig.target)
            val q=r.orientation;close(q.x*q.x+q.y*q.y+q.z*q.z+q.w*q.w,1.0)
            for(vp in listOf(CanvasSize(1080,1920),CanvasSize(1920,1080),CanvasSize(720,720),CanvasSize(375,812))) {
                for(aspect in StillAspect.entries) {
                    val size=aspect.size(1440)?:StillSize.fromViewport(vp.width,vp.height,1440)
                    val crop=StillCrop.fit(vp.width,vp.height,size)
                    checkThat(crop.width<=vp.width && crop.height<=vp.height)
                    close(crop.width/crop.height,size.width.toDouble()/size.height)
                    val out=crop.exportRig(r)
                    checkThat(out.position==r.position && out.orientation==r.orientation)
                    for(p in points) {
                        val preview=requireNotNull(r.project(p,vp))
                        val output=requireNotNull(out.project(p,CanvasSize(size.width,size.height)))
                        close(preview.x/crop.scaleX,output.x)
                        close(preview.y/crop.scaleY,output.y)
                        close(preview.depthMeters,output.depthMeters)
                    }
                }
            }
        }
    }
    println("S3 projection and roll: $assertions assertions passed")
}

}
