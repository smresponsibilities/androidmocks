package com.androidmocks.app

import android.content.ContentResolver
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.androidmocks.model.StillSize
import java.util.concurrent.Executors

internal data class GalleryStillPreview(val size:StillSize, val bitmap:Bitmap)

/** A slow Gallery read must not queue behind or block a new image export.
 * Retain one physical provider read until it exits; dismiss revokes presentation.
 * This holds no Activity or viewport and never automatically launches a handler.
 */
internal class GalleryStillReview {
    sealed interface State {
        class Loading:State
        data object Closing:State
        data object Unavailable:State
        data class Ready(val identity:GalleryStillIdentity,val preview:GalleryStillPreview):State {
            val name:String get()=identity.name
        }
        class PreparingShare(val owner:Any,val current:Ready):State
        class ShareReady(val request:PreparingShare,val file:PreparedStillShare):State
        class ShareFailed(val current:Ready):State
    }

    var state by mutableStateOf<State?>(null)
        private set
    private val worker=Executors.newSingleThreadExecutor()
    private val handler=Handler(Looper.getMainLooper())
    private var inFlight by mutableStateOf<State?>(null)
    val canShare:Boolean get() = inFlight==null && (state is State.Ready || state is State.ShareFailed)

    @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.Q)
    fun open(resolver:ContentResolver,receipt:GalleryStillIdentity,verified:()->Unit) {
        if(state!=null) return
        if(inFlight!=null) { state=State.Closing; return }
        val attempt=State.Loading()
        state=attempt
        inFlight=attempt
        worker.execute {
            val preview=runCatching { StillPng.previewPublishedGallery(resolver,receipt) }.getOrNull()
            handler.post {
                if(inFlight===attempt) inFlight=null
                if(state===attempt) {
                    if(preview==null) state=State.Unavailable
                    else {
                        state=State.Ready(receipt,preview)
                        verified()
                    }
                } else {
                    // Was never submitted to Compose.
                    preview?.bitmap?.recycle()
                    if(state===State.Closing) state=null
                }
            }
        }
    }

    /** No receiver is chosen here. Only an explicit action in the live
     * Activity can stage a read-only copy of this exact visible output. */
    @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.Q)
    fun requestShare(resolver:ContentResolver,shares:StillShares,owner:Any,identity:GalleryStillIdentity) {
        if(!canShare) return
        val current=when(val displayed=state) {
            is State.Ready -> displayed
            is State.ShareFailed -> displayed.current
            else -> return
        }
        if(current.identity!==identity) return
        val request=State.PreparingShare(owner,current)
        state=request
        inFlight=request
        worker.execute {
            val bytes=runCatching { StillPng.readPublishedGallery(resolver,identity) }.getOrNull()
            val unavailable=bytes==null
            val prepared=bytes?.let {
                try { runCatching { shares.prepare(identity.format,it) }.getOrNull() }
                finally { it.fill(0) }
            }
            handler.post {
                if(inFlight===request) inFlight=null
                if(state===request) state=when {
                    prepared!=null -> State.ShareReady(request,prepared)
                    unavailable -> State.Unavailable
                    else -> State.ShareFailed(current)
                }
                else {
                    prepared?.discard()
                    if(state===State.Closing) state=null
                }
            }
        }
    }

    fun takeShare(owner:Any,identity:GalleryStillIdentity):PreparedStillShare? {
        val pending=state as? State.ShareReady ?: return null
        if(pending.request.owner!==owner || pending.request.current.identity!==identity) return null
        // Consume before the chooser can pause the existing Activity.
        state=pending.request.current
        return pending.file
    }

    fun shareLaunchFailed(identity:GalleryStillIdentity) {
        val current=state as? State.Ready ?: return
        if(current.identity===identity) state=State.ShareFailed(current)
    }

    /** Revocation drops the one-shot handoff. A blocked provider still occupies
     * one worker until it finishes, but cannot later open a chooser. */
    fun revokeShare(owner:Any) {
        when(val pending=state) {
            is State.PreparingShare -> if(pending.owner===owner) state=pending.current
            is State.ShareReady -> if(pending.request.owner===owner) {
                state=pending.request.current
                pending.file.discard()
            }
            else -> Unit
        }
    }

    fun dismiss() {
        (state as? State.ShareReady)?.file?.discard()
        state=null
    }

    fun dispose() {
        dismiss()
        worker.shutdownNow()
    }
}

internal data class GalleryReviewPanel(val state:GalleryStillReview.State,val checking:Boolean,
    val canShare:Boolean,val dismiss:()->Unit,val share:()->Unit,val revokeShare:()->Unit)

@Composable
internal fun GalleryStillReviewContent(panel:GalleryReviewPanel,dismiss:()->Unit) {
    val state=panel.state
    val shown=when(state) {
        is GalleryStillReview.State.Ready -> state
        is GalleryStillReview.State.PreparingShare -> state.current
        is GalleryStillReview.State.ShareReady -> state.request.current
        is GalleryStillReview.State.ShareFailed -> state.current
        else -> null
    }
    val status=when(state) {
        is GalleryStillReview.State.Loading -> R.string.still_gallery_review_loading
        is GalleryStillReview.State.Closing -> R.string.still_gallery_review_closing
        is GalleryStillReview.State.Unavailable -> R.string.still_gallery_review_unavailable
        is GalleryStillReview.State.PreparingShare, is GalleryStillReview.State.ShareReady -> R.string.still_gallery_share_checking
        is GalleryStillReview.State.ShareFailed -> R.string.still_share_error
        is GalleryStillReview.State.Ready -> 0
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=12.dp),
        verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Text(stringResource(if(panel.checking) R.string.still_gallery_check else R.string.still_gallery_review_title),
            style=MaterialTheme.typography.headlineSmall)
        if(status!=0) Text(stringResource(status),modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite })
        if(shown!=null) {
            Text(shown.name)
            Text(stringResource(R.string.still_gallery_review_size,shown.preview.size.width,shown.preview.size.height),
                modifier=Modifier.studioActionId(StudioActionId.REVIEW_DIMENSIONS))
            val image=remember(shown.preview.bitmap) { shown.preview.bitmap.asImageBitmap() }
            Image(image,stringResource(R.string.still_gallery_review_preview),
                Modifier.fillMaxWidth().heightIn(max=220.dp).studioActionId(StudioActionId.REVIEW_IMAGE))
            if(!panel.checking) Button(onClick=panel.share,enabled=panel.canShare,
                modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).studioActionId(StudioActionId.SHARE_REVIEW)) {
                Text(stringResource(R.string.still_gallery_share))
            }
        }
        OutlinedButton(onClick=dismiss,
            modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).studioActionId(StudioActionId.CLOSE_REVIEW)) {
            Text(stringResource(R.string.still_gallery_review_close))
        }
    }
}
