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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
        data class Ready(val name:String,val preview:GalleryStillPreview):State
    }

    var state by mutableStateOf<State?>(null)
        private set
    private val worker=Executors.newSingleThreadExecutor()
    private val handler=Handler(Looper.getMainLooper())
    private var inFlight:State.Loading?=null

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
                        state=State.Ready(receipt.name,preview)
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

    fun dismiss() { state=null }

    fun dispose() {
        dismiss()
        worker.shutdownNow()
    }
}

@Composable
internal fun GalleryStillReviewDialog(state:GalleryStillReview.State,checking:Boolean,dismiss:()->Unit) {
    AlertDialog(onDismissRequest=dismiss,
        title={ Text(stringResource(if(checking) R.string.still_gallery_check else R.string.still_gallery_review_title)) },
        text={ Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            when(state) {
                is GalleryStillReview.State.Ready -> {
                    Text(state.name)
                    Text(stringResource(R.string.still_gallery_review_size,state.preview.size.width,state.preview.size.height),
                        modifier=Modifier.studioActionId(StudioActionId.REVIEW_DIMENSIONS))
                    val image=remember(state.preview.bitmap) { state.preview.bitmap.asImageBitmap() }
                    Image(image,stringResource(R.string.still_gallery_review_preview),
                        Modifier.fillMaxWidth().heightIn(max=260.dp).studioActionId(StudioActionId.REVIEW_IMAGE))
                }
                else -> Text(stringResource(when(state) {
                    is GalleryStillReview.State.Loading -> R.string.still_gallery_review_loading
                    GalleryStillReview.State.Closing -> R.string.still_gallery_review_closing
                    else -> R.string.still_gallery_review_unavailable
                }),modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite })
            }
        } },
        confirmButton={ TextButton(onClick=dismiss,
            modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.CLOSE_REVIEW)) {
            Text(stringResource(R.string.still_gallery_review_close))
        } })
}
