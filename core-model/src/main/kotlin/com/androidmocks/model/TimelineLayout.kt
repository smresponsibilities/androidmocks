package com.androidmocks.model

import kotlin.math.abs

/** Shared proportional timeline geometry and exact 30 fps editor playhead snap. */
object TimelineLayout {
    fun starts(timeline: MotionTimeline): List<Long> {
        var time=0L
        return timeline.keyframes.map { key -> time.also { time += key.holdUs+key.transitionUs } }
    }
    const val EDITOR_FPS = 30
    private val rate = VideoRate(EDITOR_FPS)
    fun frameCount(durationUs: Long): Long = rate.frameCount(durationUs)
    private const val US_PER_SECOND = 1_000_000L

    /** Unlike the slider, deliberate exact-time entry never snaps the requested position. */
    fun seekSeconds(durationUs: Long,text: String): Long? {
        require(durationUs in 0..MotionTimeline.MAX_DURATION_US)
        return MotionSeconds.parse(text)?.takeIf { it <= durationUs }
    }

    /** Human-facing frame numbers start at one. The exact end pose isn't a sampled frame. */
    fun seekFrame(durationUs: Long,text: String): Long? {
        val count = frameCount(durationUs)
        val value = text.trim()
        if (value.length !in 1..4 || value.any { it !in '0'..'9' }) return null
        val number = value.toLong().takeIf { it in 1..count } ?: return null
        return rate.frameTimeUs(number-1,durationUs)
    }

    fun frameNumberAt(durationUs: Long,timeUs: Long): Long? {
        require(durationUs in 0..MotionTimeline.MAX_DURATION_US)
        if (timeUs !in 0 until durationUs) return null
        val index = lowerSampleIndex(timeUs)
        return (index+1).takeIf { rate.frameTimeUs(index,durationUs)==timeUs }
    }

    private fun lowerSampleIndex(timeUs: Long) = ((timeUs+1)*EDITOR_FPS-1)/US_PER_SECOND

    /** Frame timestamps use the same rational floor as export; the timeline end
     * is offered as an extra preview position, never as an export frame. */
    fun step(timeUs: Long,durationUs: Long,forward: Boolean): Long {
        require(durationUs in 0..MotionTimeline.MAX_DURATION_US)
        val t = timeUs.coerceIn(0,durationUs)
        if (durationUs == 0L || (forward && t == durationUs) || (!forward && t == 0L)) return t
        val count = rate.frameCount(durationUs)
        if (t == durationUs) return rate.frameTimeUs(count-1,durationUs)
        // floor(n*1e6/30) <= t is equivalent to n*1e6 < (t+1)*30.
        val i = lowerSampleIndex(t)
        val lower = rate.frameTimeUs(i,durationUs)
        return when {
            forward && i+1 < count -> rate.frameTimeUs(i+1,durationUs)
            forward -> durationUs
            lower < t -> lower
            else -> rate.frameTimeUs(i-1,durationUs)
        }
    }

    fun snap(timeUs: Long,durationUs: Long): Long {
        require(durationUs in 0..MotionTimeline.MAX_DURATION_US)
        val t = timeUs.coerceIn(0,durationUs)
        if (t==durationUs || durationUs==0L) return t
        val i = lowerSampleIndex(t)
        val low = rate.frameTimeUs(i,durationUs)
        val high = step(t,durationUs,forward=true)
        return if(abs(t-low)<=abs(high-t)) low else high
    }

    private data class Insertion(val index: Int,val offset: Long,val split: Pair<MotionEase,MotionEase>?)

    private fun insertionAt(timeline: MotionTimeline,timeUs: Long): Insertion? {
        val keys = timeline.keyframes
        if (timeUs <= 0 || timeUs >= timeline.durationUs ||
            keys.size == MotionTimeline.MAX_KEYFRAMES) return null
        val starts = starts(timeline)
        if (timeUs in starts) return null // Do not create another key at an existing cut.
        val index = starts.indexOfLast { it < timeUs }
        val key = keys[index]
        val offset = timeUs-starts[index]
        val split = if (offset <= key.holdUs) null else
            key.ease.splitAt((offset-key.holdUs).toDouble()/key.transitionUs) ?: return null
        return Insertion(index,offset,split)
    }

    fun canInsert(timeline: MotionTimeline,timeUs: Long) = insertionAt(timeline,timeUs) != null

    data class InsertedPose(val timeline: MotionTimeline,val index: Int,val rig: CameraRig)

    /** Key the displayed pose without lengthening the timeline. A hold is split
     * using a same-pose cut, while a move keeps the two halves of its eased curve. */
    fun insertPose(timeline: MotionTimeline,timeUs: Long): InsertedPose? {
        val (index,offset,split) = insertionAt(timeline,timeUs) ?: return null
        val keys = timeline.keyframes.toMutableList()
        val selected = keys[index]
        val rig = timeline.evaluate(timeUs)
        val next = if (split == null) {
            keys[index] = selected.copy(holdUs=offset,transitionUs=0)
            selected.copy(rig=rig,holdUs=selected.holdUs-offset)
        } else {
            val elapsed = offset-selected.holdUs
            keys[index] = selected.copy(transitionUs=elapsed,ease=split.first)
            MotionKeyframe(rig,transitionUs=selected.transitionUs-elapsed,ease=split.second)
        }
        keys.add(index+1,next)
        return InsertedPose(MotionTimeline(keys),index+1,rig)
    }

    /** Move a pose's start, preserving all holds and all following starts except at the end. */
    fun move(timeline: MotionTimeline,index: Int,timeUs: Long): MotionTimeline {
        val keys=timeline.keyframes
        require(index in keys.indices)
        if(index==0) return timeline
        val starts=starts(timeline)
        val low=starts[index-1]+keys[index-1].holdUs
        val high=if(index<keys.lastIndex) starts[index+1]-keys[index].holdUs else MotionTimeline.MAX_DURATION_US-keys[index].holdUs
        val end=timeUs.coerceIn(low,high)
        val out=keys.toMutableList()
        out[index-1]=keys[index-1].copy(transitionUs=end-low)
        if(index<keys.lastIndex) out[index]=keys[index].copy(transitionUs=starts[index+1]-end-keys[index].holdUs)
        return MotionTimeline(out)
    }
}
