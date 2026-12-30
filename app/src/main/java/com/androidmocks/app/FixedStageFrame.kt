package com.androidmocks.app

import android.graphics.Bitmap
import android.graphics.Rect

/** One ready image belongs to one loaded revision and one editor render generation. */
internal data class FixedStageFrame(val generation:Long,val revision:FixedStageRevision,val bitmap:Bitmap,val cinemaPercent:Int=0)

internal class FixedStagePresentation<T:Any> {
    private var current:T?=null
    var committed:T?=null
        private set

    fun target(value:T?) {
        if(current!==value) {
            current=value
            committed=null
        }
    }

    fun commit(value:T) {
        if(current===value) committed=value
    }
}

/** Observer-facing metadata comes from the real preview draw node, not its accessibility label. */
internal data class FixedStageDraw(
    val frame:FixedStageFrame,
    val boundsInWindow:Rect,
    val queued:Boolean,
)
