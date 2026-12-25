package com.androidmocks.app

import com.androidmocks.model.MotionKeyframe
import com.androidmocks.model.MotionTimeline
import com.androidmocks.model.StudioDevice
import com.androidmocks.model.StudioLookPreset
import org.junit.Assert.*
import org.junit.Test

class ProjectForkTest {
    private val home = StudioDevice.PHONE.homeRig()
    private val source = ProjectDocument.empty("source").edit(
        scene=StudioLookPreset.NIGHT.applyTo(ProjectDocument.empty("source").scene).copy(
            motion=MotionTimeline(listOf(MotionKeyframe(home,250_001),MotionKeyframe(home.orbit(45.0,5.0),80_004)))),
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
}
