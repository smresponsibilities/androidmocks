package com.androidmocks.model

import kotlin.math.pow
import kotlin.math.roundToInt

/** Explicit 8-bit SDR subset. No guessed matrix or range for untagged frames.
 * BT.709 primaries only; BT.601 primaries need a separately validated transform.
 * Convert Rec.709 nonlinear RGB through its inverse OETF to linear light, then
 * encode sRGB for the existing SRGB8_A8 screen texture.
 */
object RecordingColor {
    enum class Range { FULL, LIMITED }

    class Converter(private val range: Range) {
        // Coefficients for BT.709 Y'CbCr, precompute the 8-bit transfer LUT.
        private val transfer = IntArray(4097) { i ->
            val v=i/4096.0
            val linear=if(v<0.081) v/4.5 else ((v+0.099)/1.099).pow(1.0/0.45)
            val srgb=if(linear<=0.0031308) 12.92*linear
                else 1.055*linear.pow(1.0/2.4)-0.055
            (srgb*255).roundToInt().coerceIn(0,255)
        }

        fun argb(y: Int, cb: Int, cr: Int): Int {
            require(y in 0..255 && cb in 0..255 && cr in 0..255)
            val l=if(range==Range.LIMITED) (y-16)/219.0 else y/255.0
            val b=(cb-128)/if(range==Range.LIMITED) 224.0 else 255.0
            val r=(cr-128)/if(range==Range.LIMITED) 224.0 else 255.0
            fun channel(v: Double)=transfer[(v.coerceIn(0.0,1.0)*4096).roundToInt()]
            val red=channel(l+1.5748*r)
            val green=channel(l-0.187324*b-0.468124*r)
            val blue=channel(l+1.8556*b)
            return (255 shl 24) or (red shl 16) or (green shl 8) or blue
        }
    }
}

/** Clockwise display rotation; coordinates refer to top-down pixel rows. */
class RecordingOrientation(val codedWidth: Int,val codedHeight: Int,val clockwiseDegrees: Int) {
    init {
        require(codedWidth in 1..4096 && codedHeight in 1..4096 &&
            codedWidth.toLong()*codedHeight<=8_388_608L)
        require(clockwiseDegrees in setOf(0,90,180,270))
    }
    val width=if(clockwiseDegrees==90 || clockwiseDegrees==270) codedHeight else codedWidth
    val height=if(clockwiseDegrees==90 || clockwiseDegrees==270) codedWidth else codedHeight

    fun codedIndex(x: Int,y: Int): Int {
        require(x in 0 until width && y in 0 until height)
        return when(clockwiseDegrees) {
            0 -> y*codedWidth+x
            90 -> (codedHeight-1-x)*codedWidth+y
            180 -> (codedHeight-1-y)*codedWidth+codedWidth-1-x
            else -> x*codedWidth+codedWidth-1-y
        }
    }
}
