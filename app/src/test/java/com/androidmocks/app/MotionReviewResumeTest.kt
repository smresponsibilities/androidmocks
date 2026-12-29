package com.androidmocks.app

import com.androidmocks.model.MotionKeyframe
import com.androidmocks.model.MotionReviewRange
import com.androidmocks.model.MotionReviewScope
import com.androidmocks.model.MotionTimeline
import com.androidmocks.model.StudioComposition
import com.androidmocks.model.StudioDevice
import org.junit.Assert.*
import org.junit.Test

class MotionReviewResumeTest {
    private fun authored():ProjectDocument {
        val original=ProjectDocument.empty("motion-review")
        val device=StudioDevice.PHONE
        val timeline=MotionTimeline(listOf(
            MotionKeyframe(device.homeRig(),holdUs=200_000,transitionUs=800_000),
            MotionKeyframe(StudioComposition.HERO.rig(device),holdUs=300_000),
        ))
        return original.edit(scene=original.scene.copy(motion=timeline))
    }

    @Test fun exactRecreatedDocumentKeepsMicrosAndRebindsItsCustomRangeToTheFreshTimeline() {
        val authored=authored()
        val timeline=checkNotNull(authored.scene.motion)
        val custom=checkNotNull(MotionReviewRange.create(timeline,200_000,1_200_000))
        val receipt=checkNotNull(MotionReviewResume.capture(authored,733_333,MotionReviewScope.CUSTOM,custom,true))
        // The Android integration test covers actual persistence/recreation;
        // the JVM exercises identity rebinding without relying on Android's
        // org.json runtime (only stubbed in local unit tests).
        val loadedTimeline=MotionTimeline(timeline.keyframes.map { it.copy() })
        val restored=authored.copy(scene=authored.scene.copy(motion=loadedTimeline))
        assertEquals(authored,restored)
        assertNotSame(timeline,loadedTimeline)
        assertNull(custom.forTimeline(loadedTimeline))
        val review=checkNotNull(receipt.restore(restored,cleanOpen=true))
        assertEquals(733_333L,review.timeUs)
        assertEquals(MotionReviewScope.CUSTOM,review.scope)
        assertTrue(review.repeat)
        val rebound=checkNotNull(review.range)
        assertNull(rebound.forTimeline(timeline))
        val bounds=checkNotNull(rebound.forTimeline(loadedTimeline))
        assertEquals(200_000L,bounds.startUs)
        assertEquals(1_200_000L,bounds.endUs)
    }

    @Test fun refusesOtherProjectAnyDifferentSnapshotAndUnhealthyRestore() {
        val authored=authored()
        val receipt=checkNotNull(MotionReviewResume.capture(authored,733_333,MotionReviewScope.WHOLE,null,false))
        assertNull(receipt.restore(authored.fork("other",false),cleanOpen=true))
        assertNull(receipt.restore(authored.copy(revision=authored.revision+1),cleanOpen=true))
        assertNull(receipt.restore(authored.copy(scene=authored.scene.copy(screenFit=ScreenFit.COVER)),cleanOpen=true))
        assertNull(receipt.restore(authored.copy(screenMedia=ProjectMedia("ab".repeat(32),"image/png",10,10,40)),cleanOpen=true))
        val timeline=checkNotNull(authored.scene.motion)
        val changed=timeline.replace(0,timeline.keyframes[0].copy(holdUs=210_000,transitionUs=790_000))
        assertEquals(timeline.durationUs,changed.durationUs)
        assertNull(receipt.restore(authored.copy(scene=authored.scene.copy(motion=changed)),cleanOpen=true))
        assertNull(receipt.restore(authored,cleanOpen=false))
        assertEquals(733_333L,checkNotNull(receipt.restore(authored,cleanOpen=true)).timeUs)
    }

    @Test fun bookmarkKeepsExactMicrosAndRejectsDifferentManifestAndInvalidEncoding() {
        val saved=authored()
        val timeline=checkNotNull(saved.scene.motion)
        val range=checkNotNull(MotionReviewRange.create(timeline,201_123,1_109_123))
        val resume=checkNotNull(MotionReviewResume.capture(saved,733_333,MotionReviewScope.CUSTOM,range,true))
        val digest=ByteArray(32) { it.toByte() }
        assertNull(resume.bookmark(saved.copy(revision=saved.revision+1),digest))
        assertNull(resume.bookmark(saved,ByteArray(31)))
        val encoded=checkNotNull(resume.bookmark(saved,digest))
        assertEquals(MotionReviewResume.BOOKMARK_BYTES,encoded.size)
        assertNull(MotionReviewResume.restoreBookmark(saved,encoded,ByteArray(32)))
        assertNull(MotionReviewResume.restoreBookmark(saved,encoded+0.toByte(),digest))
        assertNull(MotionReviewResume.restoreBookmark(saved,encoded.copyOf(encoded.size-1),digest))
        for((offset,value) in listOf(0 to 2,33 to 127,44 to 4,61 to 4)) {
            val malformed=encoded.clone()
            malformed[offset]=value.toByte()
            assertNull("Malformed cursor byte at $offset was accepted",
                MotionReviewResume.restoreBookmark(saved,malformed,digest))
        }
        val fresh=MotionTimeline(timeline.keyframes.map { it.copy() })
        val exact=checkNotNull(MotionReviewResume.restoreBookmark(saved.copy(scene=saved.scene.copy(motion=fresh)),encoded,digest))
        assertEquals(733_333L,exact.timeUs)
        assertEquals(MotionReviewScope.CUSTOM,exact.scope)
        assertTrue(exact.repeat)
        val rebound=checkNotNull(exact.range)
        assertNull(rebound.forTimeline(timeline))
        assertEquals(201_123L,checkNotNull(rebound.forTimeline(fresh)).startUs)
        assertEquals(1_109_123L,checkNotNull(rebound.forTimeline(fresh)).endUs)
    }

    @Test fun rejectsStaleRangeWrongCursorAndNonReviewStateWithoutClampingOrGuessing() {
        val source=authored()
        val timeline=checkNotNull(source.scene.motion)
        val stale=checkNotNull(MotionReviewRange.create(MotionTimeline(timeline.keyframes),0,timeline.durationUs))
        assertNull(MotionReviewResume.capture(source,1L,MotionReviewScope.CUSTOM,stale,false))
        assertNull(MotionReviewResume.capture(source,1L,MotionReviewScope.CUSTOM,null,false))
        assertNull(MotionReviewResume.capture(source,-1L,MotionReviewScope.WHOLE,null,false))
        assertNull(MotionReviewResume.capture(source,timeline.durationUs+1,MotionReviewScope.WHOLE,null,false))
        assertNull(MotionReviewResume.capture(source,null,MotionReviewScope.WHOLE,null,false))
        assertNull(MotionReviewResume.capture(ProjectDocument.empty("empty"),0,MotionReviewScope.WHOLE,null,false))
        val end=checkNotNull(MotionReviewResume.capture(source,timeline.durationUs,MotionReviewScope.WHOLE,null,false))
        assertEquals(timeline.durationUs,checkNotNull(end.restore(source,cleanOpen=true)).timeUs)
        val selected=checkNotNull(MotionReviewResume.capture(source,null,MotionReviewScope.SELECTED,null,true))
        assertEquals(MotionReviewScope.SELECTED,checkNotNull(selected.restore(source,cleanOpen=true)).scope)
    }
}
