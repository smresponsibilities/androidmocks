package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class ScreenshotPaletteTest {
    @Test fun boundedDeterministicQuadrants() {
        var calls=0
        val colors=listOf(0xffff0000.toInt(),0xff00ff00.toInt(),0xff0000ff.toInt(),0xffffff00.toInt())
        val sample:(Int,Int)->Int={x,y -> calls++; colors[(if(y>=1024)2 else 0)+(if(x>=1024)1 else 0)]}
        val first=ScreenshotPalette.extract(2048,2048,sample)
        assertEquals(4096,calls)
        assertEquals(listOf(0x0000ff,0x00ff00,0xff0000,0xffff00),first)
        assertEquals(first,ScreenshotPalette.extract(2048,2048,sample))
    }
    @Test fun emptyAlphaNeutralAndNearDuplicates() {
        assertTrue(ScreenshotPalette.extract(32,32){_,_->0x00ffffff}.isEmpty())
        assertEquals(listOf(0x808080),ScreenshotPalette.extract(1,1){_,_->0xff808080.toInt()})
        assertEquals(listOf(0x101010),ScreenshotPalette.extract(2,1){x,_->if(x==0)0xff101010.toInt() else 0xff202020.toInt()})
        assertThrows(IllegalArgumentException::class.java){ScreenshotPalette.extract(2049,1){_,_->0}}
        assertEquals(0f,ScreenshotPalette.linear(0),0f)
        assertEquals(1f,ScreenshotPalette.linear(255),0f)
        assertEquals(.21586f,ScreenshotPalette.linear(128),.00001f)
    }
}
