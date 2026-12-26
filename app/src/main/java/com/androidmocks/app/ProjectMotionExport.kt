package com.androidmocks.app

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Looper
import androidx.annotation.RequiresApi
import com.androidmocks.model.VideoExportPlan
import com.androidmocks.model.VideoOutput
import com.androidmocks.model.VideoStage
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/** Authority belongs to one foreground editor, not a remembered project or a persisted grant.
 * Activity callbacks and the worker's irreversible publication claim share this lock.
 */
internal class MotionExportAuthority(private val requiresTopResumed:Boolean) {
    private var active:Ticket?=null
    private var resumed=false
    private var windowFocused=false
    private var topResumed=false
    private val foreground get()=resumed && windowFocused && (!requiresTopResumed || topResumed)

    @Synchronized fun onResume(hasWindowFocus:Boolean) {
        resumed=true
        windowFocused=hasWindowFocus
        if(!foreground) active=null
    }

    @Synchronized fun onTopResumed(value:Boolean) {
        topResumed=value
        if(!foreground) active=null
    }

    @Synchronized fun onWindowFocus(value:Boolean) {
        windowFocused=value
        if(!foreground) active=null
    }

    @Synchronized fun leaveForeground() {
        resumed=false
        topResumed=false
        windowFocused=false
        active=null
    }

    class Ticket internal constructor(private val authority:MotionExportAuthority,
        internal val editor:ProjectEditorSession, val document:ProjectDocument, val output:VideoOutput) :
        StagedMotionExport.SourceAuthorization {
        override fun isCurrent():Boolean=authority.isCurrent(this)
        override fun claimPublication():Boolean=authority.claim(this)
        fun revoke():Boolean=authority.revoke(this)
    }

    @Synchronized fun issue(editor:ProjectEditorSession,document:ProjectDocument,output:VideoOutput):Ticket? {
        if(!foreground) return null
        require(editor.projectId==document.projectId)
        require((document.scene.motion?.durationUs ?: 0L)>0L)
        return Ticket(this,editor,document,output).also { active=it }
    }

    @Synchronized fun retainOnly(editor:ProjectEditorSession?,document:ProjectDocument?) {
        val prior=active ?: return
        if(prior.editor!==editor || prior.document!=document) active=null
    }

    @Synchronized fun invalidate() { active=null }

    @Synchronized private fun isCurrent(ticket:Ticket):Boolean=foreground && active===ticket

    @Synchronized private fun revoke(ticket:Ticket):Boolean {
        if(active!==ticket) return false
        active=null
        return true
    }

    // This is the irreversible boundary. Do not hold the editor lock while
    // publishing through a potentially blocked provider.
    @Synchronized private fun claim(ticket:Ticket):Boolean=foreground && revoke(ticket)
}

/** Dormant app transaction; nothing in the shipping UI invokes it. The exact
 * local original is verified before creating the encoder and no source URI can enter this path.
 */
internal class ProjectMotionExport(private val store:ProjectStore,private val ticket:MotionExportAuthority.Ticket) {
    private val claimed=AtomicBoolean()
    fun cancel():Boolean=ticket.revoke()

    data class GalleryReceipt(val transfer:StagedMotionExport.Receipt,val confirmedUri:Uri?)

    /** No visible/shareable handle escapes unless the full staged bytes can be read after publishing. */
    @RequiresApi(Build.VERSION_CODES.Q)
    fun runToGallery(context:Context,stage:File):GalleryReceipt {
        var item:Uri?=null
        val transfer=run(context,stage) {
            MotionGalleryDestination.open(context).also { item=it.uri }
        }
        val confirmed=if (transfer.state.stage==VideoStage.SUCCEEDED) checkNotNull(item) else null
        return GalleryReceipt(transfer,confirmed)
    }

    fun run(context:Context,stage:File,destination:()->StagedMotionExport.PendingDestination):StagedMotionExport.Receipt {
        check(Thread.currentThread()!==Looper.getMainLooper().thread)
        check(claimed.compareAndSet(false,true)) { "Project motion export is single-use" }
        val source=ticket.document
        fun checkCurrent() { if(!ticket.isCurrent()) throw CancellationException("Motion export source changed") }
        try {
            checkCurrent()
            val pixels=source.screenMedia?.let { original ->
                val ready=store.prepareMotionScreen(original,source.scene.device,ScreenFit.valueOf(source.screenFit))
                val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15)
                try {
                    // Poll without blocking cancellation behind unrelated project I/O.
                    var frame:ScreenPixels?=null
                    while(frame==null) {
                        checkCurrent()
                        if(deadline-System.nanoTime()<=0L) throw IOException("Motion screen preparation timed out")
                        try { frame=ready.get(50,TimeUnit.MILLISECONDS) } catch (_:TimeoutException) { }
                    }
                    frame
                } finally {
                    if(!ready.isDone) ready.cancel(false)
                }
            }
            checkCurrent()
            val plan=VideoExportPlan(source.scene,ticket.output,pixels?.let(::fingerprintScreen))
            return StagedMotionExport(plan,ticket).run(stage,{ file,export,checkpoint ->
                StudioMotionEncoder(context.applicationContext,file,export,checkpoint,pixels)
            },{ file,export,checkpoint ->
                val size=export.output.size
                val verified=StagedAvcVerifier.verify(file,size.width,size.height,export.output.rate,export.durationUs) {
                    checkpoint(); false
                }
                StagedMotionExport.Inspection(verified.frameCount,verified.bytes)
            },destination)
        } finally { ticket.revoke() }
    }
}
