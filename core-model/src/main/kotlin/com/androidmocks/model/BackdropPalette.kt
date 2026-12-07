package com.androidmocks.model

import kotlin.math.abs
import kotlin.math.roundToInt

/** Deterministic studio tint from the dominant already-bounded screenshot swatch.
 * HSL saturation is restrained in sRGB; luminance is measured in linear RGB.
 */
object BackdropPalette {
    fun studioTint(rgb:Int,finish:StudioFinish):Int {
        require(rgb in 0..0xffffff)
        val r=(rgb shr 16 and 255)/255.0
        val g=(rgb shr 8 and 255)/255.0
        val b=(rgb and 255)/255.0
        val hi=maxOf(r,g,b);val lo=minOf(r,g,b);val delta=hi-lo
        val sourceL=(hi+lo)/2
        val saturation=if(delta==0.0) .15 else
            (delta/(1-abs(2*sourceL-1))).coerceIn(.15,.32)
        // Neutral images receive a muted slate rather than an arbitrary red hue.
        val hue=if(delta==0.0) 3.7 else when(hi) {
            r -> ((g-b)/delta+6)%6
            g -> (b-r)/delta+2
            else -> (r-g)/delta+4
        }
        fun color(l:Double):Int {
            val c=(1-abs(2*l-1))*saturation
            val x=c*(1-abs(hue%2-1))
            val (rr,gg,bb)=when(hue.toInt()) {
                0 -> Triple(c,x,0.0);1 -> Triple(x,c,0.0)
                2 -> Triple(0.0,c,x);3 -> Triple(0.0,x,c)
                4 -> Triple(x,0.0,c);else -> Triple(c,0.0,x)
            }
            val m=l-c/2
            fun channel(v:Double)=((v+m)*255).roundToInt().coerceIn(0,255)
            return (channel(rr) shl 16) or (channel(gg) shl 8) or channel(bb)
        }
        val target=if(finish==StudioFinish.OBSIDIAN || finish==StudioFinish.DEEP_SLATE) .83 else .17
        var lower=0.0;var upper=1.0
        repeat(20) {
            val mid=(lower+upper)/2
            if(luminance(color(mid))<target) lower=mid else upper=mid
        }
        return color((lower+upper)/2)
    }

    fun luminance(rgb:Int):Double = .2126*ScreenshotPalette.linear(rgb shr 16 and 255)+
        .7152*ScreenshotPalette.linear(rgb shr 8 and 255)+.0722*ScreenshotPalette.linear(rgb and 255)
}
