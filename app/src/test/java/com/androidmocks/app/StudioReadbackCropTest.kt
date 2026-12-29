package com.androidmocks.app

import com.androidmocks.model.*
import kotlin.math.abs

class StudioReadbackCropTest {
    @org.junit.Test fun readbackGenerationAndGradientGeometry() {
    var checks = 0
    fun checkThat(value: Boolean) { check(value); checks++ }
    val gate = StillReadbackGate()
    for (i in 0 until 1000) {
        val previous = gate.begin()
        checkThat(runCatching { gate.begin() }.isFailure)
        checkThat(gate.finish(previous)) // timeout or completion
        val current = gate.begin()
        checkThat(current > previous)
        checkThat(!gate.finish(previous)) // late callback
        checkThat(gate.active == current)
        checkThat(gate.finish(current))
        checkThat(!gate.finish(current)) // duplicate callback
        checkThat(gate.active == null)
    }
    // A landmark on the actual preview gradient quad must map to the same
    // normalized location as a crop of the preview, without re-scaling the quad.
    for (device in StudioDevice.entries) for (yaw in listOf(0.0,28.0,180.0)) {
        val rig = device.homeRig().orbit(yaw,13.0).roll(25.0).pan(.01,.02)
        for (vp in listOf(CanvasSize(1080,1920),CanvasSize(1920,1080),CanvasSize(720,720))) {
            val t = GradientBackdrop.transform(rig,vp.width,vp.height)
            fun point(x:Double,y:Double) = Vec3(t[0]*x+t[4]*y+t[12], t[1]*x+t[5]*y+t[13],t[2]*x+t[6]*y+t[14])
            for (aspect in StillAspect.entries) {
                val size = aspect.size(1440) ?: StillSize.fromViewport(vp.width,vp.height,1440)
                val crop = StillCrop.fit(vp.width,vp.height,size)
                val out = crop.exportRig(rig)
                for (p in listOf(point(-.3,.3),point(0.0,0.0),point(.2,-.2))) {
                    val a = requireNotNull(rig.project(p,vp))
                    val b = requireNotNull(out.project(p,CanvasSize(size.width,size.height)))
                    checkThat(abs(a.x/crop.scaleX-b.x)<1e-8)
                    checkThat(abs(a.y/crop.scaleY-b.y)<1e-8)
                }
            }
        }
    }
    println("S3 readback generation and gradient crop: $checks assertions passed")
}

}
