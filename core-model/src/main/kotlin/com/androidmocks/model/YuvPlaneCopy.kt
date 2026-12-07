package com.androidmocks.model

import java.nio.ByteBuffer

/** Copy only the visible crop, accounting for position, row padding and interleaved chroma. */
object YuvPlaneCopy {
    fun copy(buffer:ByteBuffer,rowStride:Int,pixelStride:Int,left:Int,top:Int,width:Int,height:Int):ByteArray {
        require(rowStride>0 && pixelStride>0 && left>=0 && top>=0 && width>0 && height>0)
        require(width.toLong()*height<=8_388_608L)
        require((left.toLong()+width-1)*pixelStride<rowStride)
        val first=buffer.position().toLong()+top.toLong()*rowStride+left.toLong()*pixelStride
        val last=first+(height-1L)*rowStride+(width-1L)*pixelStride
        require(first>=buffer.position() && last>=first && last<buffer.limit()) { "YUV plane exceeds accessible bounds" }
        return ByteArray(width*height) { i ->
            buffer.get((first+(i/width).toLong()*rowStride+(i%width).toLong()*pixelStride).toInt())
        }
    }
}
