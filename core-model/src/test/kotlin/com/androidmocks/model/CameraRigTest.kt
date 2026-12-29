package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*
import kotlin.random.Random

class CameraRigTest {
    private val origin = Vec3(0.0, 0.0, 0.0)
    private val canvas = CanvasSize(1080, 1440)
    private fun close(a: Double, b: Double) = assertEquals(a, b, 1e-9)
    private fun close(a: Vec3, b: Vec3) { close(a.x,b.x); close(a.y,b.y); close(a.z,b.z) }

    @Test fun knownWorldYawAndLocalPitch() {
        val rig = CameraRig().orbit(90.0, 0.0)
        close(Vec3(0.4,0.0,0.0), rig.position)
        close(Vec3(0.0,-0.4,0.0), CameraRig().orbit(0.0,90.0).position)
        val both = rig.orbit(0.0,90.0)
        close(Vec3(0.0,-0.4,0.0), both.position)
        close(Vec3(0.0,0.0,-0.4), both.cameraSpace(origin))
    }

    @Test fun polePassageAndFullRevolution() {
        var rig = CameraRig()
        repeat(360) {
            rig = rig.orbit(0.0,1.0)
            val p = requireNotNull(rig.project(origin, canvas))
            close(0.0,p.x); close(0.0,p.y); close(0.4,p.depthMeters)
        }
        close(CameraRig().position,rig.position)
        val q = rig.orientation
        close(1.0,abs(q.w))
        close(0.0,q.x); close(0.0,q.y); close(0.0,q.z)
    }

    @Test fun panIsLocalAndDollyClamps() {
        val rig = CameraRig().orbit(90.0,0.0)
        val moved = rig.pan(0.1,0.2)
        close(Vec3(0.0,0.2,-0.1),moved.target)
        close(Vec3(0.4,0.2,-0.1),moved.position)
        close(CameraRig.MIN_DISTANCE, rig.dolly(Double.MIN_VALUE).distanceMeters)
        close(CameraRig.MAX_DISTANCE, rig.dolly(Double.MAX_VALUE).distanceMeters)
        close(0.2,rig.dolly(0.5).distanceMeters)
        assertEquals(CameraRig.Default,moved.reset())
    }

    @Test fun projectionLandmarksAndExtremeAspects() {
        val rig = CameraRig(verticalFovDegrees=90.0)
        for (size in listOf(canvas,CanvasSize(8192,1),CanvasSize(1,8192))) {
            val p=requireNotNull(rig.project(Vec3(0.2*size.aspectRatio,0.2,0.0),size))
            close(0.5,p.x); close(0.5,p.y); close(0.4,p.depthMeters)
            assertTrue(p.inFrame)
        }
        assertNull(rig.project(Vec3(0.0,0.0,0.5),canvas))
    }

    @Test fun dynamicClippingIncludesEveryCornerAndRejectsEyeCrossing() {
        val bounds=WorldBounds(Vec3(-0.07,-0.1,-0.03),Vec3(0.07,0.1,0.03))
        for (angle in 0..360 step 5) {
            val rig=CameraRig().orbit(angle.toDouble(),angle/2.0)
            val camera=rig.cameraFor(bounds)
            for (corner in bounds.corners()) {
                val depth=-rig.cameraSpace(corner).z
                assertTrue(depth>camera.nearMeters && depth<camera.farMeters)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            CameraRig().cameraFor(WorldBounds(origin,Vec3(0.0,0.0,0.5)))
        }
    }

    @Test fun randomOrbitMaintainsUnitQuaternionAndTargetProjection() {
        val random=Random(91033)
        var rig=CameraRig()
        repeat(10000) {
            rig=rig.orbit(random.nextDouble(-720.0,720.0),random.nextDouble(-720.0,720.0))
            val q=rig.orientation
            close(1.0,q.x*q.x+q.y*q.y+q.z*q.z+q.w*q.w)
            val p=requireNotNull(rig.project(rig.target,canvas))
            close(0.0,p.x); close(0.0,p.y); close(rig.distanceMeters,p.depthMeters)
        }
    }

    @Test fun invalidInputsFailClosed() {
        assertThrows(IllegalArgumentException::class.java) { CameraRig(distanceMeters=0.0) }
        assertThrows(IllegalArgumentException::class.java) { CameraRig().orbit(Double.NaN,0.0) }
        assertThrows(IllegalArgumentException::class.java) { CameraRig().pan(Double.POSITIVE_INFINITY,0.0) }
        assertThrows(IllegalArgumentException::class.java) { CameraRig().dolly(-1.0) }
        assertThrows(IllegalArgumentException::class.java) { WorldBounds(Vec3(1.0,0.0,0.0),origin) }
    }
}
