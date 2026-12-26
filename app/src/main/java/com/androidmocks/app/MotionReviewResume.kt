package com.androidmocks.app

import com.androidmocks.model.MotionReviewRange
import com.androidmocks.model.MotionReviewScope

/** Volatile configuration continuity. It carries neither bytes, a renderer,
 * an export authority, nor a running playback clock. Never store it in a Bundle.
 */
internal class MotionReviewResume private constructor(
    private val source:ProjectDocument,
    private val timeUs:Long?,
    private val scope:MotionReviewScope,
    private val bounds:Pair<Long,Long>?,
    private val repeat:Boolean,
) {
    data class Review(val timeUs:Long?,val scope:MotionReviewScope,val range:MotionReviewRange?,val repeat:Boolean)

    fun restore(opened:ProjectDocument,cleanOpen:Boolean):Review? {
        if(!cleanOpen || opened!=source) return null
        val timeline=opened.scene.motion ?: return null
        // The persisted document can be structurally equal but uses a fresh
        // timeline instance. Authorize a new range for that exact instance.
        val range=bounds?.let { MotionReviewRange.create(timeline,it.first,it.second) ?: return null }
        if(scope!=MotionReviewScope.WHOLE && scope.window(timeline,opened.motionIndex,range)==null) return null
        return Review(timeUs,scope,range,repeat)
    }

    companion object {
        fun capture(source:ProjectDocument,timeUs:Long?,scope:MotionReviewScope,
            range:MotionReviewRange?,repeat:Boolean):MotionReviewResume? {
            val timeline=source.scene.motion ?: return null
            if(timeUs!=null && timeUs !in 0..timeline.durationUs) return null
            val limits=range?.let { it.forTimeline(timeline) ?: return null }
            if(scope!=MotionReviewScope.WHOLE && scope.window(timeline,source.motionIndex,range)==null) return null
            if(timeUs==null && scope==MotionReviewScope.WHOLE && limits==null && !repeat) return null
            return MotionReviewResume(source,timeUs,scope,limits?.let { it.startUs to it.endUs },repeat)
        }
    }
}
