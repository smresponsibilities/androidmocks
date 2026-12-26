package com.androidmocks.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import java.util.concurrent.Executors

/** Retained across configuration changes, never retains Activity/Surface/Engine. */
internal class StillExportRetainer {
    val session = StillExportSession()
    val galleryReview = GalleryStillReview()
    private var galleryImage by mutableStateOf<PublishedGalleryStill?>(null)
    private var galleryProject by mutableStateOf<String?>(null)
    private var galleryAttempt:PendingGalleryWrite?=null

    val canCancelExport:Boolean get() {
        revision
        return session.canCancelPreparation || galleryAttempt?.canCancel==true
    }

    fun stageGallery(token:Long,attempt:PendingGalleryWrite) {
        check(token==session.generation && session.stage==StillExportSession.Stage.PUBLISHING &&
            session.destination==StillDestination.GALLERY && galleryAttempt==null)
        galleryAttempt=attempt
        message=R.string.still_gallery_pending
        changed()
    }

    fun gallerySealed(token:Long) {
        val attempt=galleryAttempt ?: return
        if(token==session.generation && session.stage==StillExportSession.Stage.PUBLISHING) {
            if(attempt.publicationClaimed && galleryProject!=null) message=R.string.still_finishing
            changed()
        }
    }

    fun cancelExport() {
        val attempt=galleryAttempt
        if(attempt==null) cancelPreparation()
        else if(attempt.cancel()) {
            message=R.string.still_cancelling
            changed()
        }
    }

    fun markGalleryProject(id:String) { galleryProject=id }

    fun galleryImageFor(id:String?):PublishedGalleryStill? =
        galleryImage.takeIf { id!=null && galleryProject==id }

    fun keepGalleryFor(id:String) {
        if(galleryProject!=null && galleryProject!=id) {
            galleryAttempt?.cancel()
            clearGalleryReview()
            message=0
        }
    }

    fun clearGalleryReview() {
        galleryReview.dismiss()
        if(galleryImage!=null && message==R.string.still_saved) message=0
        galleryImage=null
        galleryProject=null
    }
    val worker = Executors.newSingleThreadExecutor()
    var revision by mutableIntStateOf(0)
        private set
    var message by mutableIntStateOf(0)
    fun changed() { revision++ }
    fun finish(token: Long, message: Int) {
        val cancelled = session.cancellationPending
        if(session.finish(token)) {
            this.message=if(cancelled) R.string.still_cancelled else message
            changed()
        }
    }
    fun finishGallery(token:Long,receipt:GalleryStillWrite,message:Int) {
        if(session.stage!=StillExportSession.Stage.PUBLISHING || session.destination!=StillDestination.GALLERY) return
        if(session.finish(token)) {
            galleryAttempt=null
            galleryImage=receipt.image.takeIf { galleryProject!=null }
            this.message=if(galleryProject!=null) message else 0
            changed()
        }
    }
    fun cancelPreparation() {
        message = when (session.cancelPreparation()) {
            StillExportSession.Cancel.REFUSED -> return
            StillExportSession.Cancel.DRAINING -> R.string.still_cancelling
            StillExportSession.Cancel.DISCARDED -> R.string.still_cancelled
        }
        changed()
    }
    fun viewportDestroyed() {
        val cancelled = session.cancellationPending
        if (session.cancelCapture()) {
            message=if(cancelled) R.string.still_cancelled else R.string.still_error
            changed()
        }
    }
    fun dispose() {
        galleryAttempt?.cancel()
        galleryAttempt=null
        clearGalleryReview()
        session.finish(session.generation)
        worker.shutdown()
        galleryReview.dispose()
    }
}
