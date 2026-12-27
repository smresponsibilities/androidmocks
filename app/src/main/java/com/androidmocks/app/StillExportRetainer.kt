package com.androidmocks.app

import android.content.ContentResolver
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import java.util.concurrent.Executors

/** Retained across configuration changes, never retains Activity/Surface/Engine. */
internal class StillExportRetainer {
    val session = StillExportSession()
    val galleryReview = GalleryStillReview()
    private var galleryWrite by mutableStateOf<GalleryStillWrite?>(null)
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

    fun beginGallery(id:String,name:String,format:StillFormat):Long =
        session.begin(name,format,StillDestination.GALLERY,id).also { galleryProject=id }

    fun takeGallery(id:String?,projectLoading:Boolean):StillExportSession.GalleryHandoff.Publish? =
        when(val next=session.takeGallery(id,projectLoading)) {
            is StillExportSession.GalleryHandoff.Publish -> next
            StillExportSession.GalleryHandoff.DifferentProject -> {
                clearGalleryReview()
                message=R.string.still_gallery_original_project
                changed()
                null
            }
            StillExportSession.GalleryHandoff.NotReady, StillExportSession.GalleryHandoff.WaitingForProject -> null
        }

    fun restoreGalleryCheck(projectId:String,still:GalleryStillIdentity) {
        if(session.stage!=StillExportSession.Stage.IDLE || galleryWrite!=null) return
        galleryProject=projectId
        galleryWrite=GalleryStillWrite(StillPublication.Result.GALLERY_PUBLISH_UNCONFIRMED,still)
        message=R.string.still_gallery_recovery_available
    }

    val needsGalleryVerification:Boolean get() =
        galleryWrite?.result==StillPublication.Result.GALLERY_PUBLISH_UNCONFIRMED

    fun galleryCheckFor(id:String?):GalleryStillIdentity? =
        galleryWrite?.identity.takeIf {
            id!=null && galleryProject==id &&
                (message==R.string.still_saved || message==R.string.still_gallery_publish_unconfirmed ||
                    message==R.string.still_gallery_recovery_available)
        }

    fun galleryShareFor(id:String?):GalleryStillIdentity? =
        galleryWrite?.image.takeIf { id!=null && galleryProject==id && message==R.string.still_saved }

    @RequiresApi(Build.VERSION_CODES.Q)
    fun checkGallery(resolver:ContentResolver,id:String) {
        val identity=galleryCheckFor(id) ?: return
        val receipt=galleryWrite ?: return
        galleryReview.open(resolver,identity) {
            // A dismissal, new export or project switch cannot attach an old
            // asynchronous confirmation to the new Studio scene.
            if(galleryProject==id && galleryWrite===receipt &&
                receipt.result==StillPublication.Result.GALLERY_PUBLISH_UNCONFIRMED) {
                galleryWrite=GalleryStillWrite(StillPublication.Result.VERIFIED,identity)
                message=R.string.still_saved
            }
        }
    }

    fun keepGalleryFor(id:String) {
        if(galleryProject!=null && galleryProject!=id) {
            galleryAttempt?.cancel()
            clearGalleryReview()
            message=0
        }
    }

    fun clearGalleryReview() {
        galleryReview.dismiss()
        if(galleryWrite!=null &&
            (message==R.string.still_saved || message==R.string.still_gallery_publish_unconfirmed ||
                message==R.string.still_gallery_recovery_available)) message=0
        galleryWrite=null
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
            galleryWrite=receipt.takeIf { galleryProject!=null && receipt.identity!=null }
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
