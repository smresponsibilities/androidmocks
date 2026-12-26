package com.androidmocks.model

/** Keeps the reviewed microsecond interval as one authored timeline, with no resampling. */
object MotionTrim {
    fun keep(timeline: MotionTimeline,startUs: Long,endUs: Long): MotionTimeline? {
        if (startUs<0 || endUs<=startUs || endUs>timeline.durationUs ||
            startUs==0L && endUs==timeline.durationUs) return null
        val keys=timeline.keyframes
        val kept=mutableListOf<MotionKeyframe>()
        var begin=0L
        var lastMoveTarget: CameraRig?=null
        for ((index,key) in keys.withIndex()) {
            val holdEnd=begin+key.holdUs
            val segmentEnd=holdEnd+if(index<keys.lastIndex) key.transitionUs else 0L
            if (begin==segmentEnd && begin>startUs && begin<endUs) {
                // Retain intermediate instantaneous authored poses inside the interval.
                kept.add(key)
                lastMoveTarget=null
            } else if (begin<endUs && segmentEnd>startUs && begin<segmentEnd) {
                val from=maxOf(begin,startUs)
                val until=minOf(segmentEnd,endUs)
                val hold=(minOf(holdEnd,until)-from).coerceAtLeast(0)
                val moveFrom=maxOf(holdEnd,from)
                val move=(until-moveFrom).coerceAtLeast(0)
                val rig=if (from<=holdEnd) key.rig else timeline.evaluate(from)
                val ease=if (move==0L) key.ease else key.ease.portion(
                    (moveFrom-holdEnd).toDouble()/key.transitionUs,
                    (until-holdEnd).toDouble()/key.transitionUs) ?: return null
                kept.add(MotionKeyframe(rig,hold,move,ease))
                lastMoveTarget=if (move==0L) null
                    else if (until==segmentEnd) keys[index+1].rig else timeline.evaluate(until)
            }
            begin=segmentEnd
        }
        // The last move must keep its original approach to an out-point cut. The
        // exact out pose can be different because evaluation is right-continuous.
        lastMoveTarget?.let { kept.add(MotionKeyframe(it,0,0)) }
        val terminal=timeline.evaluate(endUs)
        if (kept.last().rig!=terminal) kept.add(MotionKeyframe(terminal,0,0))
        if (kept.size>MotionTimeline.MAX_KEYFRAMES) return null
        return MotionTimeline(kept).also { check(it.durationUs==endUs-startUs) }
    }

    fun edit(scene: Scene,range: MotionReviewRange): Scene? {
        val source=scene.motion ?: return null
        val bounds=range.forTimeline(source) ?: return null
        return keep(source,bounds.startUs,bounds.endUs)?.let { scene.copy(motion=it) }
    }
}
