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
    var galleryImage by mutableStateOf<PublishedGalleryStill?>(null)
        private set
    fun clearGalleryReview() {
        galleryReview.dismiss()
        galleryImage=null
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
            galleryImage=receipt.image
            this.message=message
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
        clearGalleryReview()
        session.finish(session.generation)
        worker.shutdown()
        galleryReview.dispose()
    }
}
