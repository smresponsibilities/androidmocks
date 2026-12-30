package com.androidmocks.app

import com.androidmocks.model.StillSize
import com.androidmocks.model.StagePanoramaSlides
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class FixedStageStillBatchTest {
    private val revision=FixedStageRevision("exact","digest")
    private val all=FixedStageStillFrame.entries
    private val batch=FixedStageStillBatch(revision,all)
    private val scrim=byteArrayOf(42,28,10)

    private class Row {
        var pending=true
        var discarded=false
        val contents=ByteArrayOutputStream()
        fun output(wrongRead:Boolean=false,before:()->Unit={})=StillOutputTarget(
            write={contents},
            read={ByteArrayInputStream(if(wrongRead) byteArrayOf(0) else contents.toByteArray())},
            publish={ pending=false; true },
            discard={ check(pending); discarded=true; true },
            beforeVisibility=before,
        )
    }

    @Test fun framePackReframesAtExactSizesAndNeverReusesARequestedName() {
        assertEquals(listOf(StillSize(1024,1024),StillSize(576,1024),StillSize(1024,576),StillSize(1008,432)),
            FixedStageStillFrame.stillChoices.map { it.size })
        assertEquals(all.take(3),FixedStageStillFrame.defaultSelection)
        assertEquals(listOf(0,1,2),FixedStageStillFrame.slideChoices.map { it.slideIndex })
        assertTrue(FixedStageStillFrame.slideChoices.all { it.size==StillSize(336,336) })
        val one=FixedStageStillBatch(revision,listOf(all[0]))
        assertNotEquals(batch.name(all[0]),one.name(all[0]))
        assertThrows(IllegalArgumentException::class.java) { one.name(all[1]) }
        assertThrows(IllegalArgumentException::class.java) { FixedStageStillBatch(revision,listOf(all[0],all[0])) }
        assertThrows(IllegalArgumentException::class.java) { FixedStageStillBatch(revision,emptyList()) }
    }

    @Test fun pendingPanoramaSlidesRequireTheOriginalReadbackAndReviewedSample() {
        val source=FixedStageSlideSource(revision,50,StagePanoramaSlides.capture(
            ByteBuffer.allocate(StagePanoramaSlides.CAPTURE_SIZE.byteCount)))
        val slides=FixedStageStillFrame.slideChoices
        val retry=FixedStageStillBatch(revision,slides.drop(1),cinemaPercent=50,retainedSlides=source)
        assertSame(source,retry.retainedSlides)
        assertTrue(retry.name(slides[1]).endsWith("-panorama-slide-2.png"))
        assertThrows(IllegalArgumentException::class.java) { FixedStageStillBatch(revision,slides.drop(1)) }
        assertThrows(IllegalArgumentException::class.java) { FixedStageStillBatch(revision,slides.reversed()) }
        assertThrows(IllegalArgumentException::class.java) { FixedStageStillBatch(revision,listOf(slides[0],slides[2])) }
        assertThrows(IllegalArgumentException::class.java) {
            FixedStageStillBatch(revision,slides.drop(1),cinemaPercent=0,retainedSlides=source)
        }
        assertThrows(IllegalArgumentException::class.java) {
            FixedStageStillBatch(FixedStageRevision("other","digest"),slides.drop(1),cinemaPercent=50,retainedSlides=source)
        }
    }

    @Test fun cancelSecondPendingImageAndRetryOnlyUnfinishedWithoutTouchingTheFirst() {
        val progress=FixedStageBatchProgress<Row>(batch)
        val first=Row()
        val a=checkNotNull(progress.next(all[0]))
        assertEquals(StillPublication.Result.VERIFIED,
            StillPublication.saveGallery(scrim,first.output(),a) { !first.pending })
        progress.verified(a,first)
        val second=Row()
        val b=checkNotNull(progress.next(all[1]))
        assertEquals(StillPublication.Result.CANCELLED,
            StillPublication.saveGallery(scrim,second.output(before=progress::cancel),b) { !second.pending })
        progress.stop(b,FixedStageBatchProgress.Stop.CANCELLED)
        assertTrue(second.discarded)
        assertFalse(first.pending)
        assertFalse(first.discarded)
        assertArrayEquals(scrim,first.contents.toByteArray())
        val state=progress.state()
        assertEquals(listOf(all[0]),state.verified.map { it.frame })
        assertEquals(all.drop(1),state.retry)
        val retry=FixedStageStillBatch(revision,state.retry)
        assertNotEquals(batch.name(all[1]),retry.name(all[1]))
        val retryRun=FixedStageBatchProgress<Row>(retry)
        for(frame in retry.frames) {
            val row=Row()
            val attempt=checkNotNull(retryRun.next(frame))
            assertEquals(StillPublication.Result.VERIFIED,
                StillPublication.saveGallery(scrim,row.output(),attempt) { !row.pending })
            retryRun.verified(attempt,row)
        }
        assertEquals(all.drop(1),retryRun.state().verified.map { it.frame })
        assertNull(retryRun.state().stopped)
        assertArrayEquals(scrim,first.contents.toByteArray())
    }

    @Test fun aRaceAfterClaimKeepsTheVisibleRowButNeverStartsTheNext() {
        val progress=FixedStageBatchProgress<Row>(batch)
        val row=Row()
        val attempt=checkNotNull(progress.next(all[0]))
        assertEquals(StillPublication.Result.VERIFIED,
            StillPublication.saveGallery(scrim,row.output(),attempt) { progress.cancel(); !row.pending })
        progress.verified(attempt,row)
        assertFalse(row.discarded)
        assertNull(progress.next(all[1]))
        assertEquals(all.drop(1),progress.state().retry)
    }

    @Test fun verifiedRollbackCanRetryButAmbiguousVisibilityCannot() {
        val progress=FixedStageBatchProgress<Row>(batch)
        val corrupt=Row()
        val a=checkNotNull(progress.next(all[0]))
        assertEquals(StillPublication.Result.FAILED,
            StillPublication.saveGallery(scrim,corrupt.output(wrongRead=true),a) { false })
        progress.stop(a,FixedStageBatchProgress.Stop.FAILED)
        assertTrue(corrupt.discarded)
        assertEquals(all,progress.state().retry)

        val next=FixedStageBatchProgress<Row>(batch)
        val uncertain=Row()
        val b=checkNotNull(next.next(all[0]))
        assertEquals(StillPublication.Result.GALLERY_PUBLISH_UNCONFIRMED,
            StillPublication.saveGallery(scrim,uncertain.output(),b) { false })
        next.stop(b,FixedStageBatchProgress.Stop.UNCONFIRMED)
        assertFalse(uncertain.discarded)
        assertTrue(next.state().retry.isEmpty())
        assertTrue(next.state().verified.isEmpty())
    }
}
