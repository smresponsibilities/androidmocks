package com.androidmocks.model

import kotlin.math.abs

/** Shared proportional timeline geometry and exact 30 fps editor playhead snap. */
object TimelineLayout {
    fun starts(timeline: MotionTimeline): List<Long> {
        var time=0L
        return timeline.keyframes.map { key -> time.also { time += key.holdUs+key.transitionUs } }
    }
    fun snap(timeUs: Long,durationUs: Long): Long {
        require(durationUs in 0..MotionTimeline.MAX_DURATION_US)
        val t=timeUs.coerceIn(0,durationUs)
        if(t==durationUs || durationUs==0L) return t
        val rate=VideoRate(30)
        val index=t*30/1_000_000L
        val a=rate.frameTimeUs(index.coerceAtMost(rate.frameCount(durationUs)-1),durationUs)
        val b=if(index+1<rate.frameCount(durationUs)) rate.frameTimeUs(index+1,durationUs) else durationUs
        return if(abs(t-a)<=abs(b-t)) a else b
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
