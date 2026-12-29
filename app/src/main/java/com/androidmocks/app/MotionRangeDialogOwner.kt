package com.androidmocks.app

import com.androidmocks.model.MotionReviewRange
import com.androidmocks.model.MotionTimeline

/** Identity of the input a range edit is allowed to modify. Layout is not identity. */
internal data class MotionRangeDialogOwner private constructor(
    val source:MotionTimeline,
    val edit:MotionPoseEditScope,
    val bookmark:MotionReviewRange?,
) {
    companion object {
        fun of(source:MotionTimeline?,edit:MotionPoseEditScope?,bookmark:MotionReviewRange?,
            wantRange:Boolean):MotionRangeDialogOwner? =
            if(wantRange && source!=null && source.durationUs>0L && edit!=null)
                MotionRangeDialogOwner(source,edit,bookmark) else null
    }
}
