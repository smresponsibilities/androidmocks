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

    @Test fun customRangeValidatesTheAuthoredDomainRatherThanClamping() {
        for ((inPoint,outPoint) in listOf(-1L to 500L,127L to 127L,900L to 700L,0L to 1077L,
            Long.MIN_VALUE to 0L,0L to Long.MAX_VALUE)) {
            assertNull(MotionReviewRange.create(aTrack,inPoint,outPoint))
        }
        assertNull(MotionReviewScope.CUSTOM.window(aTrack,0,null))
        assertNull(MotionReviewRange.create(MotionTimeline(listOf(MotionKeyframe(rig,0,0))),0,1))
        val last=checkNotNull(MotionReviewRange.create(aTrack,1075,1076))
        assertEquals(1076L,checkNotNull(last.forTimeline(aTrack)).endUs)
    }

    @Test fun customReviewNeverSilentlyAppliesToAnEquivalentNewOrEditedTimeline() {
        val custom=checkNotNull(MotionReviewRange.create(aTrack,141,901))
        val first=checkNotNull(MotionReviewScope.CUSTOM.window(aTrack,0,custom))
        assertSame(first,MotionReviewScope.CUSTOM.window(aTrack,3,custom))
        val rebuilt=MotionTimeline.decode(aTrack.encode())
        assertEquals(aTrack,rebuilt)
        assertNull(custom.forTimeline(null))
        assertNull(MotionReviewScope.CUSTOM.window(rebuilt,0,custom))
        val changed=checkNotNull(MotionRetiming.rescale(aTrack,1700))
        assertNull(MotionReviewScope.CUSTOM.window(changed,1,custom))
        assertNotNull(MotionReviewScope.WHOLE.window(changed,1,custom))
        assertEquals(736L,MotionReviewScope.SELECTED.window(aTrack,1,custom)?.startUs)
    }

    @Test fun unquantizedCustomLoopAndExactOutPoseLeaveTheAuthoredSequenceUntouched() {
        val original=aTrack.encode()
        val inPoint=159L
        val outPoint=779L // Authored cut, not an editor-frame boundary.
        val range=checkNotNull(MotionReviewRange.create(aTrack,inPoint,outPoint)?.forTimeline(aTrack))
        assertEquals(inPoint,range.startPlaybackFrom(0))
        assertEquals(700L,range.startPlaybackFrom(700))
        assertEquals(inPoint,range.startPlaybackFrom(outPoint))
        assertEquals(MotionPreviewWindow.Frame(778,false),range.frame(inPoint,619,false))
        val end=range.frame(inPoint,620,false)
        assertEquals(MotionPreviewWindow.Frame(outPoint,true),end)
        assertEquals(aTrack.evaluate(outPoint),aTrack.evaluate(end.timeUs))
        assertEquals(MotionPreviewWindow.Frame(inPoint,false),range.frame(inPoint,620,true))
        assertEquals(MotionPreviewWindow.Frame(inPoint+Long.MAX_VALUE%620,false),range.frame(inPoint,Long.MAX_VALUE,true))
        assertArrayEquals(original,aTrack.encode(),0.0)
        assertEquals(1L,aTrack.frameCount(30))
    }

}
