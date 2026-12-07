package com.androidmocks.app

import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import org.junit.Assert.*
import org.junit.Test

class SoftContactShadowTest {
    @Test fun alphaIsBoundedAndEdgesAreExactlyClear() {
        val image=ImageIO.read(ByteArrayInputStream(SoftContactShadow.png()))
        assertEquals(64,image.width)
        assertEquals(64,image.height)
        val center=image.getRGB(31,31) ushr 24
        assertTrue(center in 120..123)
        assertTrue(SoftContactShadow.alpha(.2,0.0)>SoftContactShadow.alpha(.5,0.0))
        assertTrue(SoftContactShadow.alpha(.5,0.0)>SoftContactShadow.alpha(.8,0.0))
        for(y in 0 until 64) for(x in 0 until 64) {
            val pixel=image.getRGB(x,y)
            assertEquals(0,pixel and 0xffffff)
            assertTrue(pixel ushr 24<=center)
            if(x==0 || x==63 || y==0 || y==63) assertEquals(0,pixel ushr 24)
        }
        assertEquals(0,SoftContactShadow.alpha(.92,0.0))
    }

    @Test fun behindMatteFadesAndStaysBehindModel() {
        val rig=com.androidmocks.model.CameraRig.Default
        val m=SoftContactShadow.behindTransform(rig,floatArrayOf(0f,0f,0f),floatArrayOf(.04f,.08f,.005f),-1f,-.5f,-1f)
        assertTrue(m[14]<-.005f)
        assertTrue(m[0]>.04f && m[9]>.08f)
        assertTrue(SoftContactShadow.behindOpacity(rig,-.08)>.5f)
        assertEquals(0f,SoftContactShadow.behindOpacity(rig.orbit(0.0,45.0),-.08),0f)
        assertEquals(0f,SoftContactShadow.behindOpacity(rig.orbit(0.0,-45.0),-.08),0f)
    }

    @Test fun floorAndFadeAreWorldSpaceAndBounded() {
        val m=SoftContactShadow.transform(0f,-.0814f,0f,.0388f,.005f,-.8f,-.8f)
        assertEquals(-.0834f,m[13],.000001f)
        assertEquals(-.0096f,m[12],.000001f)
        assertTrue(m[0]>.0388f && m[10]>.005f)
        assertEquals(0f,SoftContactShadow.opacity(-.1,-.0834),0f)
        assertEquals(0f,SoftContactShadow.opacity(-.07,-.0834),0f)
        assertTrue(SoftContactShadow.opacity(-.05,-.0834) in .1f.. .9f)
        assertEquals(1f,SoftContactShadow.opacity(0.0,-.0834),0f)
        val glb=SoftContactShadow.glb()
        assertEquals(0x46546c67,glb.int)
        assertEquals(2,glb.int)
        assertEquals(glb.limit(),glb.int)
    }
}
