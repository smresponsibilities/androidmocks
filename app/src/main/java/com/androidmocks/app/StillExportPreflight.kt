package com.androidmocks.app

import com.androidmocks.model.StillAspect
import com.androidmocks.model.StillSize

/** The renderer's surface pixel extent, not Compose density or the device screen size. */
internal data class StudioSurfaceSize(val width: Int,val height: Int) {
    init { require(width>0 && height>0) }
}

internal enum class StillScreenPreparation { READY, PREPARING, FAILED }

/** Do not publish READY before the exact texture has been bound. A failed
 * preparation must detach previous pixels instead of leaving them under the new source.
 */
internal object ScreenTextureCommit {
    fun <T:Any> finish(prepared:T?,bind:(T)->Unit,clear:()->Unit):StillScreenPreparation {
        if(prepared==null) {
            clear()
            return StillScreenPreparation.FAILED
        }
        bind(prepared)
        return StillScreenPreparation.READY
    }
}

internal enum class StillExportBlock(val label: Int) {
    IN_PROGRESS(R.string.still_working),
    PROJECT_UNAVAILABLE(R.string.still_project_unavailable),
    UNSAVED_RECOVERY(R.string.still_unsaved_recovery),
    MISSING_MEDIA(R.string.still_missing_original),
    MEDIA_ACTIVE(R.string.still_media_active),
    CAMERA_ACTIVE(R.string.still_camera_active),
    SCREEN_FAILED(R.string.still_screen_failed),
    PREVIEW_FAILED(R.string.fixture_error),
    PREVIEW_WAITING(R.string.still_wait_preview),
    NO_GALLERY(R.string.still_gallery_unavailable),
}

/** One policy feeds the sheet and the click-time guard. Native capture still rechecks its own surface and readback. */
internal object StillExportPreflight {
    fun block(projectReady: Boolean, missingMedia: Boolean, mediaActive: Boolean,cameraActive: Boolean,
        busy: Boolean,previewReady: Boolean,previewFailed: Boolean,surface: StudioSurfaceSize?,
        screen: StillScreenPreparation=StillScreenPreparation.READY,unsavedRecovery:Boolean=false): StillExportBlock? = when {
        busy -> StillExportBlock.IN_PROGRESS
        !projectReady -> StillExportBlock.PROJECT_UNAVAILABLE
        unsavedRecovery -> StillExportBlock.UNSAVED_RECOVERY
        missingMedia -> StillExportBlock.MISSING_MEDIA
        mediaActive || screen==StillScreenPreparation.PREPARING -> StillExportBlock.MEDIA_ACTIVE
        cameraActive -> StillExportBlock.CAMERA_ACTIVE
        previewFailed -> StillExportBlock.PREVIEW_FAILED
        screen==StillScreenPreparation.FAILED -> StillExportBlock.SCREEN_FAILED
        !previewReady || surface==null -> StillExportBlock.PREVIEW_WAITING
        else -> null
    }

    fun dimensions(aspect: StillAspect,longEdge: Int,surface: StudioSurfaceSize?): StillSize? =
        aspect.size(longEdge) ?: surface?.let { StillSize.fromViewport(it.width,it.height,longEdge) }
}
