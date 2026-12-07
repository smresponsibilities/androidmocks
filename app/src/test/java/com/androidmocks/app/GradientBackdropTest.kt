package com.androidmocks.app

import com.androidmocks.model.CameraRig
import com.androidmocks.model.CanvasSize
import com.androidmocks.model.Vec3
import org.junit.Assert.*
import org.junit.Test

class GradientBackdropTest {
    @Test fun coversEveryAspectAndCameraOrientation() {
        for (rig in listOf(CameraRig(), CameraRig().orbit(73.0,38.0).pan(.12,-.05), CameraRig().orbit(190.0,92.0))) {
            for (size in listOf(CanvasSize(320,640),CanvasSize(640,320),CanvasSize(256,256))) {
                val m = GradientBackdrop.transform(rig,size.width,size.height)
                for (x in listOf(-1.0,1.0)) for (y in listOf(-1.0,1.0)) {
                    val world = Vec3(m[0]*x+m[4]*y+m[12],m[1]*x+m[5]*y+m[13],m[2]*x+m[6]*y+m[14])
                    val p = requireNotNull(rig.project(world,size))
                    assertEquals(x*1.01,p.x,1e-5)
                    assertEquals(y*1.01,p.y,1e-5)
                    assertEquals(8.0,p.depthMeters,1e-5)
                }
            }
        }
    }

    @Test fun glbHasAlignedChunksAndRadialFalloff() {
        val bytes = GradientBackdrop.glb()
        assertEquals(0x46546c67,bytes.int)
        assertEquals(2,bytes.int)
        assertEquals(bytes.limit(),bytes.int)
        val jsonSize = bytes.int
        assertEquals(0,jsonSize%4)
        assertEquals(0x4e4f534a,bytes.int)
        bytes.position(bytes.position()+jsonSize)
        assertEquals(2064,bytes.int)
        assertEquals(0x004e4942,bytes.int)
        val bin = bytes.position()
        val colors = bin+81*12
        fun channel(vertex:Int)=bytes.get(colors+vertex*4).toInt() and 255
        val center=channel(40)
        assertTrue(center>230)
        for(corner in listOf(0,8,72,80)) assertTrue(channel(corner)<center/3)
        for(vertex in 0 until 81) assertEquals(255,bytes.get(colors+vertex*4+3).toInt() and 255)
        val indices=colors+81*4
        for(i in 0 until 384) assertTrue(bytes.getShort(indices+2*i).toInt() in 0 until 81)
        assertEquals(bytes.limit(),bin+2064)
        assertTrue(bytes.limit()<3200)
    }
}
