package com.androidmocks.model

/** Rescale authored time, not the preview's playback speed or the 30 fps sampling clock. */
object MotionRetiming {
    /** Each nonzero hold or move needs at least one microsecond; zero-duration cuts stay zero. */
    fun minimumDurationUs(timeline: MotionTimeline): Long? = activeDurations(timeline).count { it > 0L }
        .toLong().takeIf { it > 0L }

    fun rescale(timeline: MotionTimeline,targetUs: Long): MotionTimeline? {
        val sourceUs = timeline.durationUs
        if (sourceUs==targetUs || targetUs !in 1..MotionTimeline.MAX_DURATION_US || sourceUs==0L) return null
        val keys = timeline.keyframes
        var remaining = activeDurations(timeline).count { it > 0L }.toLong()
        if (targetUs < remaining) return null
        var sourceBoundary = 0L
        var destinationBoundary = 0L
        fun duration(original: Long): Long {
            if (original==0L) return 0L
            remaining--
            sourceBoundary += original
            // Round the cumulative ideal boundary, never each duration in isolation.
            // Both terms are at most five minutes: the product remains within Long.
            val ideal = (sourceBoundary*targetUs+sourceUs/2)/sourceUs
            val next = ideal.coerceIn(destinationBoundary+1,targetUs-remaining)
            return (next-destinationBoundary).also { destinationBoundary=next }
        }
        return MotionTimeline(keys.mapIndexed { i,key ->
            key.copy(holdUs=duration(key.holdUs),
                transitionUs=if(i==keys.lastIndex) key.transitionUs else duration(key.transitionUs))
        }).also { check(it.durationUs==targetUs) }
    }

    /** Do not apply a sheet result to a replacement timeline, even if it looks identical. */
    fun edit(scene: Scene,expected: MotionTimeline,targetUs: Long): Scene? {
        if (scene.motion !== expected) return null
        return rescale(expected,targetUs)?.let { scene.copy(motion=it) }
    }

    private fun activeDurations(timeline: MotionTimeline): Sequence<Long> {
        val keys = timeline.keyframes
        return keys.asSequence().flatMapIndexed { i,key ->
            if(i==keys.lastIndex) sequenceOf(key.holdUs) else sequenceOf(key.holdUs,key.transitionUs)
        }
    }
}
