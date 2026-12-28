package com.androidmocks.app

import com.androidmocks.model.StillAspect
import com.androidmocks.model.StillSize
import org.junit.Assert.*
import org.junit.Test

class StillExportPreflightTest {
    private val landscape=StudioSurfaceSize(1280,720)
    private val portrait=StudioSurfaceSize(720,1280)

    @Test fun missingMediaTakesPrecedenceOverASubmittedButPlaceholderFrame() {
        assertEquals(StillExportBlock.MISSING_MEDIA,StillExportPreflight.block(true,true,false,false,false,true,false,landscape))
        assertEquals(StillExportBlock.MISSING_MEDIA,StillExportPreflight.block(true,true,false,false,false,false,true,null))
        assertNull(StillExportPreflight.block(true,false,false,false,false,true,false,landscape))
    }

    @Test fun workAndLifecycleDisallowExportWithoutClaimingRendererFailure() {
        assertEquals(StillExportBlock.IN_PROGRESS,StillExportPreflight.block(true,true,true,true,true,false,true,null))
        assertEquals(StillExportBlock.PROJECT_UNAVAILABLE,StillExportPreflight.block(false,false,false,false,false,true,false,landscape))
        assertEquals(StillExportBlock.MEDIA_ACTIVE,StillExportPreflight.block(true,false,true,false,false,true,false,landscape))
        assertEquals(StillExportBlock.CAMERA_ACTIVE,StillExportPreflight.block(true,false,false,true,false,true,false,landscape))
        assertEquals(StillExportBlock.PREVIEW_FAILED,StillExportPreflight.block(true,false,false,false,false,false,true,null))
    }

    @Test fun inMemoryRecoveryCannotExportEvenWithAnExactSubmittedFrame() {
        assertEquals(StillExportBlock.UNSAVED_RECOVERY,StillExportPreflight.block(true,false,false,false,false,true,false,
            landscape,unsavedRecovery=true))
        assertNull(StillExportPreflight.block(true,false,false,false,false,true,false,landscape,unsavedRecovery=false))
    }

    @Test fun previewNeedsBothAnActiveSurfaceExtentAndTheFrameStatus() {
        assertEquals(StillExportBlock.PREVIEW_WAITING,StillExportPreflight.block(true,false,false,false,false,true,false,null))
        assertEquals(StillExportBlock.PREVIEW_WAITING,StillExportPreflight.block(true,false,false,false,false,false,false,portrait))
        assertNull(StillExportPreflight.block(true,false,false,false,false,true,false,portrait))
    }

    @Test fun surfaceReadyDoesNotMistakeTexturePreparationForFinishedArtwork() {
        assertEquals(StillExportBlock.MEDIA_ACTIVE,StillExportPreflight.block(true,false,false,false,false,true,false,
            landscape,StillScreenPreparation.PREPARING))
        assertEquals(StillExportBlock.SCREEN_FAILED,StillExportPreflight.block(true,false,false,false,false,true,false,
            landscape,StillScreenPreparation.FAILED))
        assertEquals(StillExportBlock.PREVIEW_FAILED,StillExportPreflight.block(true,false,false,false,false,false,true,
            null,StillScreenPreparation.FAILED))
    }

    @Test fun matchPreviewDisplaysTheSameDimensionsAsNativeSelectionForTheActualSurface() {
        assertNull(StillExportPreflight.dimensions(StillAspect.MATCH,1440,null))
        for (surface in listOf(landscape,portrait,StudioSurfaceSize(801,401),StudioSurfaceSize(1,8000))) {
            for (edge in listOf(1080,1440,2048)) {
                assertEquals(StillSize.fromViewport(surface.width,surface.height,edge),
                    StillExportPreflight.dimensions(StillAspect.MATCH,edge,surface))
            }
        }
        assertEquals(StillSize(1440,810),StillExportPreflight.dimensions(StillAspect.MATCH,1440,landscape))
        assertEquals(StillSize(810,1440),StillExportPreflight.dimensions(StillAspect.MATCH,1440,portrait))
        assertEquals(StillSize(1152,1440),StillExportPreflight.dimensions(StillAspect.PORTRAIT,1440,null))
    }
}
