package com.androidmocks.app

import com.androidmocks.model.ScreenFit
import com.androidmocks.model.StillAspect
import com.androidmocks.model.StudioLighting
import com.androidmocks.model.StudioBackground
import com.androidmocks.model.StudioDevice
import com.androidmocks.model.StudioFinish
import org.junit.Assert.*
import org.junit.Test

class FixedStageEditTest {
    private fun photo(key:Char)=ProjectMedia(key.toString().repeat(64),"image/png",48,48,127)
    private fun stage()=ProjectDocument.empty("pair").copy(screenMedia=photo('a'),
        stageCompanion=StageCompanion(StudioDevice.TABLET,StudioFinish.TITANIUM,ScreenFit.CONTAIN,photo('b')))

    @Test fun primaryPhotoAndCompanionFitRemainIndependent() {
        val initial=stage()
        val primary=FixedStageEdit.Screen(FixedStageSlot.PRIMARY,photo('c')).apply(initial)
        assertEquals(initial.stageCompanion,primary.stageCompanion)
        assertEquals(photo('c'),primary.screenMedia)
        val second=FixedStageEdit.Fit(FixedStageSlot.COMPANION,ScreenFit.COVER).apply(primary)
        assertEquals(primary.scene,second.scene)
        assertEquals(primary.screenMedia,second.screenMedia)
        assertEquals(photo('b'),second.stageCompanion?.screenMedia)
        assertEquals(ScreenFit.COVER,second.stageCompanion?.screenFit)
    }

    @Test fun clearingOneSharedReferenceNeverClearItsOtherSlot() {
        val before=stage().let { it.copy(stageCompanion=it.stageCompanion?.copy(screenMedia=it.screenMedia)) }
        val cleared=FixedStageEdit.Screen(FixedStageSlot.COMPANION,null).apply(before)
        assertNull(cleared.stageCompanion?.screenMedia)
        assertEquals(before.screenMedia,cleared.screenMedia)
        assertEquals(setOf(photo('a').sha256),cleared.mediaHashes)
        assertEquals(before.revision+1,cleared.revision)
    }

    @Test fun selectingTheAlreadySavedModelDoesNotAdvanceRevision() {
        val before=stage()
        assertSame(before,FixedStageEdit.CompanionDevice(StudioDevice.TABLET).apply(before))
    }

    @Test fun lookAndFramingPreserveBothOwnedScreensAndTheAuthoredCamera() {
        val original=stage()
        val lighter=FixedStageEdit.Light(StudioLighting.EDGE).apply(original)
        val scene=FixedStageEdit.Backdrop(StudioBackground.GRADIENT_AMBER).apply(lighter)
        val framed=FixedStageEdit.Framing(StillAspect.STORY).apply(scene)
        assertEquals(StudioLighting.EDGE,framed.scene.lighting)
        assertEquals(StudioBackground.GRADIENT_AMBER,framed.scene.background)
        assertEquals(StillAspect.STORY,framed.stillExport.aspect)
        assertEquals(original.stillExport.copy(aspect=StillAspect.STORY),framed.stillExport)
        assertEquals(original.screenMedia,framed.screenMedia)
        assertEquals(original.stageCompanion,framed.stageCompanion)
        assertEquals(original.scene.studioRig,framed.scene.studioRig)
        assertEquals(original.mediaHashes,framed.mediaHashes)
        assertEquals(original.revision+3,framed.revision)
        assertSame(framed,FixedStageEdit.Framing(StillAspect.STORY).apply(framed))
    }

    @Test fun aReusableAppearanceCommitsOnceWithoutCopyingSourceContent() {
        val destination=stage()
        val source=destination.copy(projectId="template",screenMedia=photo('c')).edit(
            scene=destination.scene.copy(background=StudioBackground.CHARCOAL,customBackgroundRgb=0x334455,
                lighting=StudioLighting.REAR),stillExport=destination.stillExport.copy(aspect=StillAspect.CLASSIC))
        val result=FixedStageEdit.Appearance(FixedStageAppearance.of(source)).apply(destination)
        assertEquals(destination.projectId,result.projectId)
        assertEquals(destination.revision+1,result.revision)
        assertEquals(destination.scene.camera,result.scene.camera)
        assertEquals(destination.scene.motion,result.scene.motion)
        assertEquals(destination.stageCompanion,result.stageCompanion)
        assertEquals(destination.mediaHashes,result.mediaHashes)
        assertEquals(StudioLighting.REAR,result.scene.lighting)
        assertEquals(0x334455,result.scene.customBackgroundRgb)
        assertEquals(StillAspect.CLASSIC,result.stillExport.aspect)
        assertSame(result,FixedStageEdit.Appearance(FixedStageAppearance.of(source)).apply(result))
    }

    @Test fun thirdScreenAndSettingsAreIsolatedAndLayoutForkDropsAllThreeImages() {
        val before=stage().copy(stageThird=StageCompanion(StudioDevice.SLAB,StudioFinish.TITANIUM,ScreenFit.CONTAIN,photo('c')))
        val third=FixedStageEdit.Screen(FixedStageSlot.THIRD,photo('d')).apply(before)
        val fit=FixedStageEdit.Fit(FixedStageSlot.THIRD,ScreenFit.COVER).apply(third)
        assertEquals(before.scene,fit.scene)
        assertEquals(before.screenMedia,fit.screenMedia)
        assertEquals(before.stageCompanion,fit.stageCompanion)
        assertEquals(photo('d'),fit.stageThird?.screenMedia)
        assertEquals(ScreenFit.COVER,fit.stageThird?.screenFit)
        assertEquals(setOf(photo('a').sha256,photo('b').sha256,photo('d').sha256),fit.mediaHashes)
        assertTrue(fit.fork("layout-only",includeImage=false).mediaHashes.isEmpty())
        assertEquals(fit.stageThird?.copy(screenMedia=null),fit.fork("layout-only",includeImage=false).stageThird)
        assertThrows(IllegalArgumentException::class.java) { fit.copy(stageCompanion=null) }
        assertThrows(IllegalArgumentException::class.java) {
            fit.copy(stageThird=fit.stageThird?.copy(screenMedia=checkNotNull(fit.screenMedia).copy(width=49)))
        }
    }

    @Test fun v7IsNotAnEditableStage() {
        val single=ProjectDocument.empty("single")
        assertThrows(IllegalStateException::class.java) {
            FixedStageEdit.Screen(FixedStageSlot.PRIMARY,photo('c')).apply(single)
        }
    }
}
