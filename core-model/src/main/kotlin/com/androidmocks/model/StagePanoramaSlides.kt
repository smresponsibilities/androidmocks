package com.androidmocks.model

import java.nio.ByteBuffer

/** A 3:1 readback, windowed into three adjacent square exports without resampling. */
class StagePanoramaSlides private constructor(private val rgba:ByteArray) {
    fun slide(index:Int):ByteBuffer {
        require(index in 0 until COUNT)
        val output=ByteBuffer.allocate(SLIDE_SIZE.byteCount)
        val rowBytes=SLIDE_SIZE.width*4
        val captureStride=CAPTURE_SIZE.width*4
        for(row in 0 until SLIDE_SIZE.height)
            output.put(rgba,row*captureStride+index*rowBytes,rowBytes)
        output.flip()
        return output.asReadOnlyBuffer()
    }

    companion object {
        const val COUNT=3
        val SLIDE_SIZE=StillSize(336,336)
        val CAPTURE_SIZE=StillSize(SLIDE_SIZE.width*COUNT,SLIDE_SIZE.height)

        fun capture(rgba:ByteBuffer):StagePanoramaSlides {
            require(rgba.limit()==CAPTURE_SIZE.byteCount)
            val input=rgba.asReadOnlyBuffer()
            input.position(0)
            val pixels=ByteArray(CAPTURE_SIZE.byteCount)
            input.get(pixels)
            return StagePanoramaSlides(pixels)
        }
    }
}
