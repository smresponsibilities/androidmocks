package com.androidmocks.app

import android.content.ContentResolver
import android.net.Uri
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
    private val abortRecovery=GalleryAbortRecovery<GalleryStillIdentity>()
    private var previousUnconfirmed by mutableStateOf<Boolean?>(null)
    private data class ReturnedDocument(val request:StillFilesRequest,val uri:Uri)
    private var returnedDocument:ReturnedDocument?=null
    private var cancellationMessage=R.string.still_cancelled

    // A registered Activity Result can arrive before the retained Studio's
    // project reload finishes. Keep only this scoped URI in live memory.
    fun holdDocument(request:StillFilesRequest,uri:Uri):Boolean {
        if(uri.scheme!="content" || !session.ownsDocument(request) || returnedDocument!=null) return false
        returnedDocument=ReturnedDocument(request,uri)
        changed()
        return true
    }

    fun takeDocument(project:ProjectDocument?,loading:Boolean):Triple<StillFilesRequest,Uri,ByteArray>? {
        val pick=returnedDocument ?: return null
        val bytes=session.documentBytes(pick.request,project,loading) ?: return null
        returnedDocument=null
        return Triple(pick.request,pick.uri,bytes)
    }

    fun retireAlternate() {
        if(session.destination==StillDestination.GALLERY) return
        finish(session.generation,R.string.still_original_project)
    }

    /** Retire a handoff that has not published yet, even if Retry later
     * makes the same edit durable. An already-started destination owns its cleanup. */
    fun retireUnsavedRecreation() {
        if(session.stage==StillExportSession.Stage.PICKER) retireAlternate()
        else applyPreparationCancellation(session.cancelPreparation(),R.string.still_unsaved_recovery)
    }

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

    fun beginGallery(source:ProjectDocument,name:String,format:StillFormat):Long {
        val id=source.projectId
        val previous=galleryCheckFor(id)
        val requiresConfirmation=confirmAnotherGallerySave
        val token=session.begin(name,format,StillDestination.GALLERY,source)
        clearGalleryReview() // Revoke its preview/share ticket even though its identity can survive cancellation.
        galleryProject=id
        if(previous!=null) abortRecovery.arm(id,token,previous,requiresConfirmation)
        return token
    }

    fun beginAlternate(source:ProjectDocument,name:String,format:StillFormat,destination:StillDestination,
        directShareMultiWindow:Boolean=false):Long {
        require(destination!=StillDestination.GALLERY)
        val id=source.projectId
        val previous=galleryCheckFor(id)
        val requiresConfirmation=confirmAnotherGallerySave
        val token=session.begin(name,format,destination,source,directShareMultiWindow)
        clearGalleryReview()
        // Files and direct Share cannot replace a Gallery publication. Keep
        // only its same-project identity, hidden until this request finishes.
        if(previous!=null) {
            galleryProject=id
            requireGalleryRecheck(previous,requiresConfirmation)
        }
        return token
    }

    private fun requireGalleryRecheck(identity:GalleryStillIdentity,requiresConfirmation:Boolean) {
        galleryWrite=GalleryStillWrite(StillPublication.Result.GALLERY_PUBLISH_UNCONFIRMED,identity)
        previousUnconfirmed=requiresConfirmation
    }

    private fun finishAbortRecovery(token:Long,cancelledBeforeVisibility:Boolean) {
        val previous=abortRecovery.finish(galleryProject,token,cancelledBeforeVisibility) ?: return
        requireGalleryRecheck(previous.identity,previous.previousUnconfirmed)
    }

    fun takeGallery(source:ProjectDocument?,projectLoading:Boolean):StillExportSession.GalleryHandoff.Publish? =
        when(val next=session.takeGallery(source,projectLoading)) {
            is StillExportSession.GalleryHandoff.Publish -> next
            StillExportSession.GalleryHandoff.DifferentSource -> {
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

    val checkGalleryLabel:Int get() = when {
        previousUnconfirmed!=null -> R.string.still_gallery_check_previous
        needsGalleryVerification -> R.string.still_gallery_check
        else -> R.string.still_gallery_review
    }
    val confirmAnotherGallerySave:Boolean get() = needsGalleryVerification && (previousUnconfirmed ?: true)

    fun galleryCheckFor(id:String?):GalleryStillIdentity? {
        revision
        return galleryWrite?.identity.takeIf { id!=null && galleryProject==id && session.stage==StillExportSession.Stage.IDLE }
    }

    fun galleryShareFor(id:String?):GalleryStillIdentity? =
        galleryWrite?.image.takeIf { galleryCheckFor(id)!=null &&
            (message==R.string.still_saved || message==R.string.still_gallery_previous_verified) }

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
                message=if(previousUnconfirmed!=null) R.string.still_gallery_previous_verified else R.string.still_saved
                previousUnconfirmed=null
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
            (message==R.string.still_saved || message==R.string.still_gallery_previous_verified ||
                message==R.string.still_gallery_publish_unconfirmed ||
                message==R.string.still_gallery_recovery_available)) message=0
        galleryWrite=null
        galleryProject=null
        previousUnconfirmed=null
        abortRecovery.clear()
    }
    val worker = Executors.newSingleThreadExecutor()
    var revision by mutableIntStateOf(0)
        private set
    var message by mutableIntStateOf(0)
    fun changed() { revision++ }
    fun finish(token: Long, message: Int) {
        val cancelled = session.cancellationPending
        if(session.finish(token)) {
            returnedDocument=null
            finishAbortRecovery(token,cancelled)
            this.message=if(cancelled) cancellationMessage else message
            cancellationMessage=R.string.still_cancelled
            changed()
        }
    }
    fun finishGallery(token:Long,receipt:GalleryStillWrite,message:Int) {
        if(session.stage!=StillExportSession.Stage.PUBLISHING || session.destination!=StillDestination.GALLERY) return
        if(session.finish(token)) {
            val cancelledBeforeVisibility=galleryAttempt?.publicationClaimed==false &&
                receipt.result==StillPublication.Result.CANCELLED
            galleryAttempt=null
            galleryWrite=receipt.takeIf { galleryProject!=null && receipt.identity!=null }
            finishAbortRecovery(token,cancelledBeforeVisibility)
            this.message=if(galleryProject!=null) message else 0
            changed()
        }
    }
    fun cancelPreparation() =
        applyPreparationCancellation(session.cancelPreparation(),R.string.still_cancelled)

    fun revokeDirectShareFocus() =
        applyPreparationCancellation(session.revokeDirectShare(),R.string.still_share_focus_required)

    fun revokeDirectShareIfWindowModeChanged(inMultiWindow:Boolean) =
        applyPreparationCancellation(session.revokeDirectShareIfWindowModeChanged(inMultiWindow),R.string.still_share_focus_required)

    private fun applyPreparationCancellation(cancel:StillExportSession.Cancel,resultMessage:Int) {
        message = when (cancel) {
            StillExportSession.Cancel.REFUSED -> return
            StillExportSession.Cancel.DRAINING -> {
                cancellationMessage=resultMessage
                R.string.still_cancelling
            }
            StillExportSession.Cancel.DISCARDED -> {
                finishAbortRecovery(session.generation,true)
                resultMessage
            }
        }
        changed()
    }
    fun viewportDestroyed() {
        val cancelled = session.cancellationPending
        if (session.cancelCapture()) {
            finishAbortRecovery(session.generation,cancelled)
            message=if(cancelled) cancellationMessage else R.string.still_error
            cancellationMessage=R.string.still_cancelled
            changed()
        }
    }
    fun dispose() {
        galleryAttempt?.cancel()
        galleryAttempt=null
        clearGalleryReview()
        returnedDocument=null
        session.finish(session.generation)
        worker.shutdown()
        galleryReview.dispose()
    }
}
