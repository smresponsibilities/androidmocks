package com.androidmocks.app

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.androidmocks.model.CameraRig
import com.androidmocks.model.MotionEase
import com.androidmocks.model.StudioComposition
import com.androidmocks.model.VideoExportPlan
import com.androidmocks.model.VideoFraming
import com.androidmocks.model.VideoOutput
import com.androidmocks.model.VideoQuality
import com.androidmocks.model.VideoStage
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Exact app-level gate with a real Studio project; the encoder and sink remain test-only. */
@RunWith(AndroidJUnit4::class)
class NativeMotionCandidateTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun studioMotionCancelsBeforePublicationAndRetriesExact720pWithItsScreen() {
        val id="test-motion-"+UUID.randomUUID()
        val intent=Intent(context,MainActivity::class.java).putExtra("studio_test_project",id)
        val store=ProjectStore.get(context)
        val evidence=File(context.cacheDir,"studio-motion-native").apply {
            if (exists()) check(deleteRecursively())
            check(mkdir())
        }
        val scratch=File(evidence,"stage").apply { check(mkdir()) }
        val output=File(evidence,"studio-motion.mp4")
        try {
            ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                awaitStudio(scenario)
                val imported=store.importPhotoStream { markerPng().inputStream() }.get(15,TimeUnit.SECONDS)
                var adopted=false
                lateinit var document: ProjectDocument
                try {
                    scenario.onActivity {
                        it.changeFit(ScreenFit.COVER)
                        it.acceptImported(imported)
                        adopted=true
                        it.selectComposition(StudioComposition.FRONT)
                        it.addMotionPose()
                        it.updateMotionSegment(0L,1_000_000L,MotionEase.LINEAR)
                        it.selectComposition(StudioComposition.HERO)
                        it.addMotionPose()
                        it.updateMotionSegment(0L,0L,MotionEase.LINEAR)
                        document=checkNotNull(it.activeDocument)
                    }
                } finally { if (!adopted) store.release(imported) }
                assertEquals(2,checkNotNull(document.scene.motion).keyframes.size)
                assertEquals(1_000_000L,document.scene.motion?.durationUs)
                store.flush(id).get(10,TimeUnit.SECONDS).getOrThrow()
                assertEquals(document,(store.load(id).get(10,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value)
                val original=store.decodePhoto(checkNotNull(document.screenMedia)).get(15,TimeUnit.SECONDS)
                val screen=try { screenPixels(original,document.scene.device,ScreenFit.valueOf(document.screenFit)) }
                    finally { original.recycle() }
                val plan=VideoExportPlan(document.scene,VideoOutput(VideoQuality.HD,VideoFraming.LANDSCAPE),
                    fingerprintScreen(screen))
                assertEquals(30L,plan.frameCount)
                assertNotEquals(plan.rigAt(0),plan.rigAt(29))
                val cancelled=StagedMotionExport(plan)
                var drained=0L
                val stopped=cancelled.run(scratch,{ file,export,checkpoint ->
                    val encoder=NativeMotionCandidateEncoder(context,file,export,checkpoint,screen)
                    object:StagedMotionExport.Encoder by encoder {
                        override fun frame(index:Long,ptsUs:Long,rig:CameraRig) {
                            encoder.frame(index,ptsUs,rig)
                            if (index==11L) {
                                drained=encoder.awaitSampleBeforeCancellation()
                                assertTrue(cancelled.requestCancel())
                            }
                        }
                    }
                },{ _,_,_ -> error("Cancelled Studio export reached verification") },{
                    error("Cancelled Studio export acquired destination")
                })
                assertEquals(VideoStage.CANCELLED,stopped.state.stage)
                assertEquals(12L,stopped.state.submitted)
                assertTrue(drained in 1L..12L)
                assertEquals(0L,stopped.bytesPublished)
                assertFalse(stopped.scratchCleanupFailed)
                assertFalse(output.exists())
                assertTrue(scratch.listFiles()!!.isEmpty())

                var inspected=false
                val retry=StagedMotionExport(plan)
                val exported=retry.run(scratch,{ file,export,checkpoint ->
                    NativeMotionCandidateEncoder(context,file,export,checkpoint,screen)
                },{ file,export,checkpoint ->
                    assertFalse(output.exists())
                    val size=export.output.size
                    val report=StagedAvcVerifier.verify(file,size.width,size.height,export.output.rate,export.durationUs) {
                        checkpoint(); false
                    }
                    inspected=true
                    StagedMotionExport.Inspection(report.frameCount,report.bytes)
                },{
                    assertTrue(inspected)
                    val pending=File.createTempFile("motion-pending-", ".mp4", evidence)
                    object:StagedMotionExport.PendingDestination {
                        override fun openOutput()=pending.outputStream()
                        override fun openPendingReadback()=pending.inputStream()
                        override fun commit() { Files.move(pending.toPath(),output.toPath(),ATOMIC_MOVE) }
                        override fun openPublishedReadback()=output.takeIf(File::isFile)?.inputStream()
                        override fun abort() { if(pending.exists()) check(pending.delete()) }
                        override fun close() = Unit
                    }
                })
                assertEquals(VideoStage.SUCCEEDED,exported.state.stage)
                assertEquals(30L,exported.state.submitted)
                assertEquals(output.length(),exported.bytesPublished)
                assertTrue(exported.bytesPublished>0L)
                assertFalse(exported.destinationCleanupFailed || exported.scratchCleanupFailed)
                assertTrue(scratch.listFiles()!!.isEmpty())
                assertEquals(setOf("stage","studio-motion.mp4"),evidence.listFiles()!!.map(File::getName).toSet())
                scenario.onActivity { assertEquals(document,it.activeDocument) }
                assertEquals(document,(store.load(id).get(10,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value)
                val destinationReceipt=if (Build.VERSION.SDK_INT>=29)
                    verifyDisposableGallery(plan,scratch,output) else "mediaStoreSkippedApi=true\n"
                File(evidence,"receipt.txt").writeText(
                    "cancelledAfterSubmitted=12\ncancelledAfterMuxed=$drained\n" +
                        "cancelledOutputAbsent=true\nprivateScratchClean=true\n" +
                        "retryFrames=30\natomicPrivatePublication=true\nstudioDocumentUnchanged=true\n" + destinationReceipt
                )
            }
        } finally { store.delete(id).get(15,TimeUnit.SECONDS) }
    }

    /**
     * Exercise the actual API 29+ MediaStore state transition with the exact video just
     * rendered. This instrumentation-only adapter owns one disposable synthetic row.
     * A reported failure after the real update must not delete a now-visible clip.
     */
    @RequiresApi(29)
    private fun verifyDisposableGallery(plan:VideoExportPlan,scratch:File,verifiedVideo:File):String {
        val resolver=context.contentResolver
        var row:Uri?=null
        var lostReplyInjected=false
        var abortCalled=false
        fun pendingState(uri:Uri):Int? =
            resolver.query(uri,arrayOf(MediaStore.Video.Media.IS_PENDING),null,null,null)?.use {
                if (it.moveToFirst()) it.getInt(0) else null
            }
        try {
            val receipt=StagedMotionExport(plan).run(scratch,{ file,_,checkpoint ->
                object:StagedMotionExport.Encoder {
                    override fun frame(index:Long,ptsUs:Long,rig:CameraRig) = checkpoint()
                    override fun finish() { checkpoint(); verifiedVideo.copyTo(file,overwrite=true) }
                    override fun close() = Unit
                }
            },{ file,export,checkpoint ->
                assertNull(row)
                val size=export.output.size
                val report=StagedAvcVerifier.verify(file,size.width,size.height,export.output.rate,export.durationUs) {
                    checkpoint(); false
                }
                StagedMotionExport.Inspection(report.frameCount,report.bytes)
            },{
                val item=checkNotNull(resolver.insert(
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),ContentValues().apply {
                        put(MediaStore.Video.Media.DISPLAY_NAME,"androidmocks-motion-probe-${UUID.randomUUID()}.mp4")
                        put(MediaStore.Video.Media.MIME_TYPE,"video/mp4")
                        put(MediaStore.Video.Media.RELATIVE_PATH,"Movies/AndroidMocksTest")
                        put(MediaStore.Video.Media.IS_PENDING,1)
                    }
                )).also { row=it }
                object:StagedMotionExport.PendingDestination {
                    override fun openOutput() = checkNotNull(resolver.openOutputStream(item,"wt"))
                    override fun openPendingReadback():java.io.InputStream? {
                        assertEquals(1,pendingState(item))
                        return resolver.openInputStream(item)
                    }
                    override fun commit() {
                        assertEquals(1,pendingState(item))
                        assertEquals(1,resolver.update(item,ContentValues().apply {
                            put(MediaStore.Video.Media.IS_PENDING,0)
                        },null,null))
                        lostReplyInjected=true
                        throw IOException("Injected lost acknowledgement after the real visibility update")
                    }
                    override fun openPublishedReadback() =
                        if (pendingState(item)==0) resolver.openInputStream(item) else null
                    override fun abort() { abortCalled=true; resolver.delete(item,null,null) }
                    override fun close() = Unit
                }
            })
            assertEquals(VideoStage.SUCCEEDED,receipt.state.stage)
            assertEquals(verifiedVideo.length(),receipt.bytesPublished)
            assertTrue(lostReplyInjected)
            assertFalse(abortCalled || receipt.destinationCleanupFailed || receipt.scratchCleanupFailed)
            assertTrue(scratch.listFiles()!!.isEmpty())
            assertEquals(0,pendingState(checkNotNull(row)))
        } finally {
            row?.let {
                if (pendingState(it)!=null) assertEquals(1,resolver.delete(it,null,null))
                assertNull(pendingState(it))
            }
        }
        return "mediaStoreLostReplyRecovered=true\nmediaStoreRoundTripExact=true\nmediaStoreSyntheticRowRemoved=true\n"
    }

    private fun awaitStudio(scenario: ActivityScenario<MainActivity>) {
        val deadline=SystemClock.elapsedRealtime()+20_000L
        while (SystemClock.elapsedRealtime()<deadline) {
            var ready=false
            scenario.onActivity { ready=it.activeDocument!=null && (it.studioViewport?.submittedFrameCount ?: 0L)>0L }
            if (ready) return
            SystemClock.sleep(50)
        }
        error("Authored Studio project never presented a native viewport")
    }

    private fun markerPng(): ByteArray {
        val bitmap=Bitmap.createBitmap(240,480,Bitmap.Config.ARGB_8888)
        try {
            val canvas=Canvas(bitmap)
            val paint=Paint()
            val colors=listOf(Color.MAGENTA,Color.CYAN,Color.MAGENTA,Color.CYAN)
            colors.forEachIndexed { i,color ->
                paint.color=color
                val x=(i%2)*120f
                val y=(i/2)*240f
                canvas.drawRect(x,y,x+120,y+240,paint)
            }
            return ByteArrayOutputStream().use { bytes ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG,100,bytes))
                bytes.toByteArray()
            }
        } finally { bitmap.recycle() }
    }
}
