package com.androidmocks.app

import com.androidmocks.model.ScreenFit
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

    @Test fun v7IsNotAnEditableStage() {
        val single=ProjectDocument.empty("single")
        assertThrows(IllegalStateException::class.java) {
            FixedStageEdit.Screen(FixedStageSlot.PRIMARY,photo('c')).apply(single)
        }
    }
}
