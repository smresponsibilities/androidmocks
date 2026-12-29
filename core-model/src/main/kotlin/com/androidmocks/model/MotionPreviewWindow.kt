package com.androidmocks.model

/** Preview-only range. The end is an extra visible pose for one-shot previews, never a loop sample. */
class MotionPreviewWindow private constructor(val startUs: Long,val endUs: Long) {
    init { require(startUs >= 0 && endUs > startUs && endUs <= MotionTimeline.MAX_DURATION_US) }
    private val durationUs = endUs-startUs
    data class Frame(val timeUs: Long, val finished: Boolean)

    fun startPlaybackFrom(cursorUs: Long?): Long = cursorUs?.takeIf { it in startUs until endUs } ?: startUs

    /** The producer supplies elapsed time from its monotonic first vsync, not wall time. */
    fun frame(fromUs: Long,elapsedUs: Long,repeat: Boolean): Frame {
        require(fromUs in startUs until endUs && elapsedUs >= 0)
        if (repeat) {
            val next = ((elapsedUs % durationUs)+(fromUs-startUs)) % durationUs
            return Frame(startUs+next,false)
        }
        val remaining = endUs-fromUs
        return if (elapsedUs >= remaining) Frame(endUs,true) else Frame(fromUs+elapsedUs,false)
    }

    companion object {
        fun entire(timeline: MotionTimeline): MotionPreviewWindow? = between(timeline,0,timeline.durationUs)

        fun between(timeline: MotionTimeline,startUs: Long,endUs: Long): MotionPreviewWindow? =
            if (startUs>=0 && endUs>startUs && endUs<=timeline.durationUs) MotionPreviewWindow(startUs,endUs)
            else null

        /** Hold and outgoing move of the selected pose. A zero-length cut is not a playable range. */
        fun selected(timeline: MotionTimeline,index: Int): MotionPreviewWindow? {
            val starts = TimelineLayout.starts(timeline)
            val start = starts.getOrNull(index) ?: return null
            val end = starts.getOrNull(index+1) ?: timeline.durationUs
            return between(timeline,start,end)
        }
    }
}


/** A review range is tied to the authored sequence it was chosen on, not merely the same duration. */
class MotionReviewRange private constructor(private val source: MotionTimeline,private val bounds: MotionPreviewWindow) {
    fun forTimeline(timeline: MotionTimeline?): MotionPreviewWindow? = bounds.takeIf { timeline===source }

    companion object {
        fun create(timeline: MotionTimeline,startUs: Long,endUs: Long): MotionReviewRange? =
            MotionPreviewWindow.between(timeline,startUs,endUs)?.let { MotionReviewRange(timeline,it) }
    }
}

enum class MotionReviewScope {
    WHOLE, SELECTED, CUSTOM;

    fun window(timeline: MotionTimeline,index: Int,custom: MotionReviewRange?): MotionPreviewWindow? = when (this) {
        WHOLE -> MotionPreviewWindow.entire(timeline)
        SELECTED -> MotionPreviewWindow.selected(timeline,index)
        CUSTOM -> custom?.forTimeline(timeline)
    }
}
