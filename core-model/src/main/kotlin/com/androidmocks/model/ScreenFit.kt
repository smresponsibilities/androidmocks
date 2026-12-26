package com.androidmocks.model

import kotlin.math.max
import kotlin.math.min

/** Crop the original to the device without stretching, or keep the entire image.
 * Cover alignment moves only along the axis with overflow (top/bottom or left/right).
 */
enum class ScreenFit(val fills:Boolean,private val alignment:Float) {
    CONTAIN(false,.5f), COVER(true,.5f), COVER_START(true,0f), COVER_END(true,1f);

    data class Placement(val left:Float,val top:Float,val right:Float,val bottom:Float)

    fun placement(sourceWidth:Int,sourceHeight:Int,viewportWidth:Int,viewportHeight:Int):Placement {
        require(sourceWidth>0 && sourceHeight>0 && viewportWidth>0 && viewportHeight>0)
        val xScale=viewportWidth.toFloat()/sourceWidth
        val yScale=viewportHeight.toFloat()/sourceHeight
        val scale=if(fills) max(xScale,yScale) else min(xScale,yScale)
        val w=sourceWidth*scale
        val h=sourceHeight*scale
        if(this==COVER_START) return Placement(0f,0f,w,h)
        val left=(viewportWidth-w)*alignment
        val top=(viewportHeight-h)*alignment
        // Keep previous center/contain rect arithmetic pixel-for-pixel.
        return if(alignment==.5f) Placement(left,top,(viewportWidth+w)/2,(viewportHeight+h)/2)
            else Placement(left,top,left+w,top+h)
    }
}
