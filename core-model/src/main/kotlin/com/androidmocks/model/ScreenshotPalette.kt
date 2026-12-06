package com.androidmocks.model

import kotlin.math.pow

/** 24-bit sRGB swatch identity. Filament skybox receives linear components. */
object ScreenshotPalette {
    const val MAX_SAMPLES = 4096
    private const val BINS = 4096
    fun extract(width: Int, height: Int, pixel: (Int,Int)->Int): List<Int> {
        require(width in 1..2048 && height in 1..2048)
        val nx=minOf(width,64); val ny=minOf(height,64)
        val count=IntArray(BINS)
        val rs=IntArray(BINS); val gs=IntArray(BINS); val bs=IntArray(BINS)
        for (y in 0 until ny) for (x in 0 until nx) {
            val p=pixel((2*x+1)*width/(2*nx),(2*y+1)*height/(2*ny))
            if ((p ushr 24)<128) continue
            val r=(p ushr 16) and 255; val g=(p ushr 8) and 255; val b=p and 255
            val k=((r ushr 4) shl 8) or ((g ushr 4) shl 4) or (b ushr 4)
            count[k]++; rs[k]+=r; gs[k]+=g; bs[k]+=b
        }
        val result=mutableListOf<Int>()
        val total=count.sum()
        for(k in count.indices.filter { count[it]>0 }.sortedWith(compareByDescending<Int>{count[it]}.thenBy{it})) {
            val n=count[k]
            if(n*100<total && result.isNotEmpty()) break
            val rgb=((rs[k]+n/2)/n shl 16) or ((gs[k]+n/2)/n shl 8) or ((bs[k]+n/2)/n)
            if(result.all{distanceSquared(it,rgb)>=48*48}) result.add(rgb)
            if(result.size==5) break
        }
        return result.toList()
    }
    private fun distanceSquared(a:Int,b:Int): Int {
        fun d(shift:Int):Int = ((a ushr shift) and 255)-((b ushr shift) and 255)
        return d(16)*d(16)+d(8)*d(8)+d(0)*d(0)
    }
    fun linear(channel:Int):Float {
        require(channel in 0..255)
        val s=channel/255.0
        return (if(s<=0.04045) s/12.92 else ((s+0.055)/1.055).pow(2.4)).toFloat()
    }
}
