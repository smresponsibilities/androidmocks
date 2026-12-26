package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class MotionSeekTest {
    @Test fun authoredCutBetweenGridSamplesCanBeReviewedAtItsExactTime() {
        val a=StudioDevice.PHONE.homeRig()
        val b=a.orbit(50.0,-20.0).dolly(.8)
        val cut=123_456L
        val timeline=MotionTimeline(listOf(MotionKeyframe(a,cut,0),MotionKeyframe(b,200_000,900_000)))
        val duration=timeline.durationUs
        val position=checkNotNull(TimelineLayout.seekSeconds(duration,"0,123456"))
        assertEquals(cut,position)
        assertNotEquals(cut,TimelineLayout.snap(position,duration)) // the old controls are intentionally grid-snapped
        assertEquals(a,timeline.evaluate(position-1))
        assertEquals(b,timeline.evaluate(position))
        assertEquals("0.123456",MotionSeconds.format(position))
        assertNull(TimelineLayout.frameNumberAt(duration,position))
    }

    @Test fun oneBasedGridIsInvertibleAndNeverPretendsEndPoseIsASample() {
        for (duration in listOf(1L,33_333L,33_334L,5_123_456L,300_000_000L)) {
            val count=TimelineLayout.frameCount(duration)
            assertEquals(0L,TimelineLayout.seekFrame(duration,"1"))
            for (n in 1..count) {
                val target=checkNotNull(TimelineLayout.seekFrame(duration,n.toString()))
                assertTrue(target<duration)
                assertEquals(n,TimelineLayout.frameNumberAt(duration,target))
            }
            assertNull(TimelineLayout.seekFrame(duration,(count+1).toString()))
            assertNull(TimelineLayout.frameNumberAt(duration,duration))
            assertEquals(duration,TimelineLayout.seekSeconds(duration,MotionSeconds.format(duration)))
        }
    }

    @Test fun captionAndJumpDoNotClampInvalidOrOverflowingRequests() {
        for (input in listOf("-0.1","1e-1","0.0333333",".110001","１２","0..1","50_000",""))
            assertNull(input,TimelineLayout.seekSeconds(110_000,input))
        for (input in listOf("+2","02.0","1e0","1,000","00001","99999999999999999999","0","-1","２",""))
            assertNull(input,TimelineLayout.seekFrame(110_000,input))
        assertEquals(100_000L,TimelineLayout.seekFrame(110_000," 4 "))
        assertNull(TimelineLayout.seekFrame(110_000,"5"))
        assertNull(TimelineLayout.frameNumberAt(110_000,-1))
        assertNull(TimelineLayout.frameNumberAt(110_000,Long.MAX_VALUE))
        assertNull(TimelineLayout.seekFrame(0,"1"))
        assertEquals(0L,TimelineLayout.seekSeconds(0,"0"))
    }
}
