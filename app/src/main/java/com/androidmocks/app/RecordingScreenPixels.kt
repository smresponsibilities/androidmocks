package com.androidmocks.app

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.media.MediaFormat
import androidx.core.graphics.createBitmap
import com.androidmocks.model.RecordingColor
import com.androidmocks.model.RecordingOrientation
import com.androidmocks.model.StudioDevice
import java.io.InterruptedIOException

/** Worker-owned conversion for explicitly tagged BT.709 or BT.601 SDR decoded frames.
 * Unknown color metadata fails closed; no untagged or BT.2020 approximation.
 * Nearest chroma sample (4:2:0) is a declared initial limitation.
 */
internal object RecordingScreenPixels {
    fun fit(frame: RecordingYuvFrame,device: StudioDevice,fit: ScreenFit,
            cancelled: () -> Boolean = { false }): ScreenPixels {
        require(frame.colorTransfer==MediaFormat.COLOR_TRANSFER_SDR_VIDEO) {
            "Recording requires explicit SDR decoder transfer metadata"
        }
        val standard=when(frame.colorStandard) {
            MediaFormat.COLOR_STANDARD_BT709 -> RecordingColor.Standard.BT709
            MediaFormat.COLOR_STANDARD_BT601_NTSC -> RecordingColor.Standard.BT601_NTSC
            MediaFormat.COLOR_STANDARD_BT601_PAL -> RecordingColor.Standard.BT601_PAL
            else -> throw IllegalArgumentException("Recording requires a supported explicit color standard")
        }
        val range=when(frame.colorRange) {
            MediaFormat.COLOR_RANGE_FULL -> RecordingColor.Range.FULL
            MediaFormat.COLOR_RANGE_LIMITED -> RecordingColor.Range.LIMITED
            else -> throw IllegalArgumentException("Recording requires explicit color range")
        }
        val orientation=RecordingOrientation(frame.width,frame.height,frame.rotation)
        val converter=RecordingColor.Converter(range,standard)
        val bitmap=createBitmap(orientation.width,orientation.height,Bitmap.Config.ARGB_8888,
            false,ColorSpace.get(ColorSpace.Named.SRGB))
        try {
            val row=IntArray(orientation.width)
            for(y in 0 until orientation.height) {
                active(cancelled)
                for(x in row.indices) {
                    val index=orientation.codedIndex(x,y)
                    val sx=index%frame.width
                    val sy=index/frame.width
                    row[x]=converter.argb(frame.luma(sx,sy),
                        frame.chromaU(sx/2,sy/2),frame.chromaV(sx/2,sy/2))
                }
                bitmap.setPixels(row,0,row.size,0,y,row.size,1)
            }
            active(cancelled)
            return screenPixels(bitmap,device,fit).also { active(cancelled) }
        } finally { bitmap.recycle() }
    }

    fun thumbnail(frame:RecordingYuvFrame,cancelled:()->Boolean):Bitmap {
        require(frame.colorTransfer==MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        val standard=when(frame.colorStandard) {
            MediaFormat.COLOR_STANDARD_BT709 -> RecordingColor.Standard.BT709
            MediaFormat.COLOR_STANDARD_BT601_NTSC -> RecordingColor.Standard.BT601_NTSC
            MediaFormat.COLOR_STANDARD_BT601_PAL -> RecordingColor.Standard.BT601_PAL
            else -> error("Unsupported thumbnail color standard")
        }
        val range=when(frame.colorRange) {
            MediaFormat.COLOR_RANGE_FULL -> RecordingColor.Range.FULL
            MediaFormat.COLOR_RANGE_LIMITED -> RecordingColor.Range.LIMITED
            else -> error("Unsupported thumbnail range")
        }
        val o=RecordingOrientation(frame.width,frame.height,frame.rotation)
        val scale=96.0/maxOf(o.width,o.height)
        val w=(o.width*scale).toInt().coerceAtLeast(1)
        val h=(o.height*scale).toInt().coerceAtLeast(1)
        val converter=RecordingColor.Converter(range,standard)
        val bitmap=createBitmap(w,h)
        try {
            val row=IntArray(w)
            for(y in 0 until h) {
                active(cancelled)
                for(x in 0 until w) {
                    val index=o.codedIndex(x*o.width/w,y*o.height/h)
                    val sx=index%frame.width;val sy=index/frame.width
                    row[x]=converter.argb(frame.luma(sx,sy),frame.chromaU(sx/2,sy/2),frame.chromaV(sx/2,sy/2))
                }
                bitmap.setPixels(row,0,w,0,y,w,1)
            }
            return bitmap
        } catch(failure:Throwable) {bitmap.recycle();throw failure}
    }

    private fun active(cancelled: () -> Boolean) {
        if(cancelled() || Thread.currentThread().isInterrupted)
            throw InterruptedIOException("Recording color conversion cancelled")
    }
}
