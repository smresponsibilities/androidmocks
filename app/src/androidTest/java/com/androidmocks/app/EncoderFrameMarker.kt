package com.androidmocks.app

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/** Test-only 8x18 grid. Top/bottom rows anchor contrast and orientation.
 * Middle 16 rows encode big-endian index, media PTS and CRC32.
 */
internal object EncoderFrameMarker {
    fun pixels(index: Int,ptsUs: Long): ScreenPixels {
        require(index>=0 && ptsUs>=0)
        val payload=ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
        payload.putInt(index).putLong(ptsUs)
        val crc=CRC32().apply { update(payload.array(),0,12) }
        payload.putInt(crc.value.toInt())
        val bytes=payload.array()
        val cell=16
        val width=8*cell
        val height=18*cell
        val rgba=ByteBuffer.allocateDirect(width*height*4)
        for(y in 0 until height) for(x in 0 until width) {
            val col=x/cell
            val row=y/cell
            val bit=when(row) {
                0 -> col%2
                17 -> 1-col%2
                else -> {
                    val i=(row-1)*8+col
                    (bytes[i/8].toInt() ushr (7-i%8)) and 1
                }
            }
            val value=if(bit==0) 0.toByte() else 255.toByte()
            rgba.put(value).put(value).put(value).put(255.toByte())
        }
        rgba.flip()
        return ScreenPixels(width,height,rgba)
    }
}
