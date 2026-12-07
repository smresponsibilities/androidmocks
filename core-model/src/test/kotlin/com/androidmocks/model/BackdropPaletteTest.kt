package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class BackdropPaletteTest {
    @Test fun deterministicClampedContrastForEveryFinish() {
        for(source in listOf(0,0xffffff,0xff0000,0x00ff00,0x0000ff,0x205342,0x808080))
            for(finish in StudioFinish.entries) {
                val result=BackdropPalette.studioTint(source,finish)
                assertEquals(result,BackdropPalette.studioTint(source,finish))
                val luma=BackdropPalette.luminance(result)
                val light=finish==StudioFinish.OBSIDIAN || finish==StudioFinish.DEEP_SLATE
                assertTrue(if(light) luma in .78.. .88 else luma in .10.. .24)
                val channels=listOf(result shr 16 and 255,result shr 8 and 255,result and 255).map { it/255.0 }
                val hi=channels.max();val lo=channels.min()
                val saturation=(hi-lo)/(1-abs(hi+lo-1))
                assertTrue(saturation in .13.. .35)
            }
    }
}
