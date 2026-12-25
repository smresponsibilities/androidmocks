package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class MotionPreviewWindowTest {
    private val rig = StudioDevice.PHONE.homeRig()
    private val b = rig.orbit(40.0,-10.0)
    private val aTrack = MotionTimeline(listOf(
        MotionKeyframe(rig,127,609,MotionEase.EASE_IN),MotionKeyframe(b,43,0),
        MotionKeyframe(rig,0,0),MotionKeyframe(b,297,123),
    ))

    @Test fun authoredSectionsContainHoldAndOutgoingMoveButNotDormantTerminalTransition() {
        val starts = listOf(0L to 736L,736L to 779L,779L to 779L,779L to 1076L)
        for ((index,limits) in starts.withIndex()) {
            val window = MotionPreviewWindow.selected(aTrack,index)
            if (limits.first == limits.second) assertNull(window)
            else assertEquals(limits,checkNotNull(window).let { it.startUs to it.endUs })
        }
        assertNull(MotionPreviewWindow.selected(aTrack,-1))
        assertNull(MotionPreviewWindow.selected(aTrack,4))
        assertNull(MotionPreviewWindow.entire(MotionTimeline(listOf(MotionKeyframe(rig,0,0)))))
    }

    @Test fun oneShotReachesTheDestinationAtTheExactRightContinuousCut() {
        val window = checkNotNull(MotionPreviewWindow.selected(aTrack,1))
        assertEquals(MotionPreviewWindow.Frame(778L,false),window.frame(736L,42L,false))
        assertEquals(MotionPreviewWindow.Frame(779L,true),window.frame(736L,43L,false))
        assertEquals(MotionPreviewWindow.Frame(779L,true),window.frame(736L,Long.MAX_VALUE,false))
        assertEquals(aTrack.evaluate(779L),aTrack.evaluate(window.frame(736L,Long.MAX_VALUE,false).timeUs))
    }

    @Test fun repeatUsesTheHalfOpenRangeWithoutDriftEvenAfterAVeryLongStall() {
        val window = checkNotNull(MotionPreviewWindow.selected(aTrack,1))
        assertEquals(MotionPreviewWindow.Frame(736L,false),window.frame(736L,43L,true))
        assertEquals(MotionPreviewWindow.Frame(777L,false),window.frame(740L,43L*12-6,true))
        val expected = 736L+((Long.MAX_VALUE%43L)+4L)%43L
        assertEquals(MotionPreviewWindow.Frame(expected,false),window.frame(740L,Long.MAX_VALUE,true))
        assertTrue((0L..2_000L).all { window.frame(744L,it,true).timeUs in 736L until 779L })
    }

    @Test fun restartUsesTheCorrectRangeAndDoesNotEditTheTimelineOrItsExportClock() {
        val existing = aTrack.encode()
        val window = checkNotNull(MotionPreviewWindow.selected(aTrack,3))
        for (cursor in listOf(null,0L,778L,1076L,Long.MAX_VALUE)) assertEquals(779L,window.startPlaybackFrom(cursor))
        assertEquals(801L,window.startPlaybackFrom(801L))
        val whole = checkNotNull(MotionPreviewWindow.entire(aTrack))
        assertEquals(aTrack.durationUs,whole.frame(0L,aTrack.durationUs,false).timeUs)
        assertEquals(0L,whole.frame(0L,aTrack.durationUs,true).timeUs)
        assertArrayEquals(existing,aTrack.encode(),0.0)
        assertEquals(aTrack,MotionTimeline.decode(existing))
    }
}
