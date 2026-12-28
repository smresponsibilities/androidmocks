package com.androidmocks.app

import com.androidmocks.model.MotionKeyframe
import com.androidmocks.model.MotionReviewRange
import com.androidmocks.model.MotionTimeline
import com.androidmocks.model.StudioDevice
import com.androidmocks.model.StudioLookPreset
import com.androidmocks.model.withStudioRig
import org.junit.Assert.*
import org.junit.Test

class ProjectForkTest {
    private val home = StudioDevice.PHONE.homeRig()
    private val source = ProjectDocument.empty("source").edit(
        scene=StudioLookPreset.NIGHT.applyTo(ProjectDocument.empty("source").scene).copy(
            motion=MotionTimeline(listOf(MotionKeyframe(home,80_001,170_000),MotionKeyframe(home.orbit(45.0,5.0),80_004)))),
        screenMedia=ProjectMedia("b".repeat(64),"image/png",360,800,12003),
        screenFit="COVER",motionIndex=1,
    )

    @Test fun setupRecoveryKeepsSceneAndTimingButCarriesNoMediaReference() {
        val copy = source.fork("new-setup",includeImage=false)
        assertEquals("new-setup",copy.projectId)
        assertEquals(0L,copy.revision)
        assertSame(source.scene,copy.scene)
        assertEquals(1,copy.motionIndex)
        assertEquals("COVER",copy.screenFit)
        assertNull(copy.screenMedia)
        assertTrue(copy.mediaHashes.isEmpty())
        assertNotNull(source.screenMedia)
        assertEquals(1L,source.revision)
    }

    @Test fun fullCopyKeepsTheValidatedMediaIdentityAndRejectsInvalidDestinations() {
        val copy = source.fork("full-copy",includeImage=true)
        assertEquals("full-copy",copy.projectId)
        assertSame(source.screenMedia,copy.screenMedia)
        assertEquals(source.mediaHashes,copy.mediaHashes)
        assertEquals(source.scene,copy.scene)
        assertThrows(IllegalArgumentException::class.java) { source.fork("source",includeImage=false) }
        assertThrows(IllegalArgumentException::class.java) { source.fork("../escape",includeImage=false) }
        assertThrows(IllegalArgumentException::class.java) {
            source.edit(screenMedia=null).fork("missing-image",includeImage=true)
        }
    }
    @Test fun reviewVariantZeroBasesItsOwnMotionAndPreservesOriginalLookMediaTimingAndRevision() {
        val timeline=checkNotNull(source.scene.motion)
        val editing=source.edit(scene=source.scene.withStudioRig(home.orbit(-30.0,12.0)))
        val end=timeline.durationUs-22_119
        val review=checkNotNull(MotionReviewRange.create(timeline,110_011,end))
        val variant=checkNotNull(editing.motionVariant(review))
        val fork=variant.fork("short-reveal",includeImage=true)
        val shorter=checkNotNull(fork.scene.motion)

        assertEquals(0L,fork.revision)
        assertEquals(0,fork.motionIndex)
        assertNotEquals(editing.scene.studioRig,timeline.evaluate(110_011))
        assertEquals(timeline.evaluate(110_011),fork.scene.studioRig)
        assertEquals(editing.scene,fork.scene.copy(motion=timeline).withStudioRig(checkNotNull(editing.scene.studioRig)))
        assertEquals(source.stillExport,fork.stillExport)
        assertEquals("COVER",fork.screenFit)
        assertSame(source.screenMedia,fork.screenMedia)
        assertEquals(end-110_011,shorter.durationUs)
        assertEquals(timeline.evaluate(110_011),shorter.evaluate(0))
        assertEquals(timeline.evaluate(end),shorter.evaluate(shorter.durationUs))
        assertSame(timeline,source.scene.motion)
        assertEquals(1L,source.revision)
        assertEquals(1,source.motionIndex)
    }

    @Test fun staleWholeAndLayoutOnlyReviewNeverFallBackToFullCopyOrCarryMedia() {
        val timeline=checkNotNull(source.scene.motion)
        val reviewed=checkNotNull(MotionReviewRange.create(timeline,10_111,40_007))
        val stale=source.copy(scene=source.scene.copy(motion=MotionTimeline(timeline.keyframes)))
        assertNull(stale.motionVariant(reviewed))
        val whole=checkNotNull(MotionReviewRange.create(timeline,0,timeline.durationUs))
        assertNull(source.motionVariant(whole))

        val variant=checkNotNull(source.motionVariant(reviewed)).fork("layout-version",includeImage=false)
        assertEquals(emptySet<String>(),variant.mediaHashes)
        assertEquals(29_896L,variant.scene.motion?.durationUs)
        assertNotNull(source.screenMedia)
    }

}
