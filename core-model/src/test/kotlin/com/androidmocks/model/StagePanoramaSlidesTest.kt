package com.androidmocks.model

import java.nio.ByteBuffer
import java.nio.ReadOnlyBufferException
import org.junit.Assert.*
import org.junit.Test

class StagePanoramaSlidesTest {
    @Test fun threeSlidesReconstructEverySourcePixelAndRemainIsolatedFromSourceEdits() {
        val size=StagePanoramaSlides.CAPTURE_SIZE
        val original=ByteArray(size.byteCount) { i -> ((i*13) xor (i/7) xor (i/1303)).toByte() }
        val src=ByteBuffer.wrap(original.copyOf())
        src.position(17)
        val saved=StagePanoramaSlides.capture(src)
        assertEquals(17,src.position())
        src.put(0,127)
        val slices=(0 until StagePanoramaSlides.COUNT).map(saved::slide)
        assertTrue(slices.all { it.isReadOnly && it.limit()==StagePanoramaSlides.SLIDE_SIZE.byteCount })
        assertThrows(ReadOnlyBufferException::class.java) { slices.first().put(0,0) }
        val rowBytes=StagePanoramaSlides.SLIDE_SIZE.width*4
        val stitched=ByteBuffer.allocate(size.byteCount)
        for(y in 0 until size.height) for(slice in slices)
            for(i in 0 until rowBytes) stitched.put(slice.get(y*rowBytes+i))
        assertArrayEquals(original,stitched.array())
    }

    @Test fun rejectsOutOfBoundsIndicesAndNonExactReadbacks() {
        val size=StagePanoramaSlides.CAPTURE_SIZE
        assertThrows(IllegalArgumentException::class.java) { StagePanoramaSlides.capture(ByteBuffer.allocate(size.byteCount-1)) }
        assertThrows(IllegalArgumentException::class.java) { StagePanoramaSlides.capture(ByteBuffer.allocate(size.byteCount+1)) }
        val panorama=StagePanoramaSlides.capture(ByteBuffer.allocate(size.byteCount))
        assertThrows(IllegalArgumentException::class.java) { panorama.slide(-1) }
        assertThrows(IllegalArgumentException::class.java) { panorama.slide(3) }
    }
}
