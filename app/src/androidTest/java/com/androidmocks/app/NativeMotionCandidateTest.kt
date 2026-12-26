package com.androidmocks.app

import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.lifecycle.Lifecycle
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
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Exact private gate with a real Studio project and the dormant app-owned encoder. */
@RunWith(AndroidJUnit4::class)
class NativeMotionCandidateTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun studioMotionCancelsBeforePublicationAndRetriesExact720pWithItsScreen() {
        if(Build.VERSION.SDK_INT<29) throw AssertionError("Studio motion destination gate requires scoped MediaStore")
        val id="test-motion-"+UUID.randomUUID()
        val switchedId="test-motion-switch-"+UUID.randomUUID()
        val quality=VideoOutput(VideoQuality.HD,VideoFraming.LANDSCAPE)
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
                val plan=VideoExportPlan(document.scene,quality,
                    fingerprintScreen(screen))
                assertEquals(30L,plan.frameCount)
                assertNotEquals(plan.rigAt(0),plan.rigAt(29))
                val cancelled=StagedMotionExport(plan)
                var drained=0L
                val stopped=cancelled.run(scratch,{ file,export,checkpoint ->
                    val encoder=StudioMotionEncoder(context,file,export,checkpoint,screen)
                    object:StagedMotionExport.Encoder by encoder {
                        override fun frame(index:Long,ptsUs:Long,rig:CameraRig) {
                            encoder.frame(index,ptsUs,rig)
                            if (index==11L) {
                                drained=awaitMuxedSample(encoder)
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

                verifyDeferredRetirement(plan,scratch,output,screen)
                fun appExport():ProjectMotionExport {
                    var job:ProjectMotionExport?=null
                    scenario.onActivity { job=it.authorizeDormantMotionExport(quality) }
                    return checkNotNull(job)
                }
                val exported=appExport().run(context,scratch) {
                    assertFalse(output.exists())
                    val pending=File.createTempFile("motion-pending-", ".mp4", evidence)
                    object:StagedMotionExport.PendingDestination {
                        override fun openOutput()=pending.outputStream()
                        override fun openPendingReadback()=pending.inputStream()
                        override fun commit() { Files.move(pending.toPath(),output.toPath(),ATOMIC_MOVE) }
                        override fun openPublishedReadback()=output.takeIf(File::isFile)?.inputStream()
                        override fun abort() { if(pending.exists()) check(pending.delete()) }
                        override fun close() = Unit
                    }
                }
                assertEquals(VideoStage.SUCCEEDED,exported.state.stage)
                assertEquals(30L,exported.state.submitted)
                assertEquals(output.length(),exported.bytesPublished)
                assertTrue(exported.bytesPublished>0L)
                assertFalse(exported.destinationCleanupFailed || exported.scratchCleanupFailed)
                assertTrue(scratch.listFiles()!!.isEmpty())
                assertEquals(setOf("stage","studio-motion.mp4"),evidence.listFiles()!!.map(File::getName).toSet())
                scenario.onActivity { assertEquals(document,it.activeDocument) }
                assertEquals(document,(store.load(id).get(10,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value)
                val destinationReceipt=verifyDisposableGallery(plan,scratch,output)
                val galleryStartedAt=SystemClock.elapsedRealtime()
                val published=appExport().runToGallery(context,scratch)
                val galleryPipelineMs=SystemClock.elapsedRealtime()-galleryStartedAt
                val item=checkNotNull(published.confirmedUri)
                val resolver=context.contentResolver
                val galleryEvidence=File(evidence,"studio-motion-gallery.mp4")
                try {
                    assertEquals(VideoStage.SUCCEEDED,published.transfer.state.stage)
                    assertEquals(30L,published.transfer.state.submitted)
                    assertFalse(published.transfer.destinationCleanupFailed || published.transfer.scratchCleanupFailed)
                    assertEquals(0,pendingState(item))
                    // The external host oracle must inspect Gallery's actual visible
                    // bytes, not its earlier private stage or a second encode.
                    checkNotNull(resolver.openInputStream(item)).use { input ->
                        galleryEvidence.outputStream().use { input.copyTo(it) }
                    }
                    assertEquals(published.transfer.bytesPublished,galleryEvidence.length())
                    assertTrue(galleryEvidence.length()>0L)
                } finally {
                    assertEquals(1,resolver.delete(item,null,null))
                    assertNull(pendingState(item))
                }
                assertTrue(scratch.listFiles()!!.isEmpty())
                val stale=appExport()
                var staleRow:Uri?=null
                var readPendingBytes=false
                var aborts=0
                var visibilityRequests=0
                try {
                    val rejected=stale.run(context,scratch) {
                        val transport=MotionGalleryDestination.open(context)
                        val pending=transport.uri.also { staleRow=it }
                        object:StagedMotionExport.PendingDestination by transport {
                            override fun openPendingReadback():InputStream {
                                assertEquals(1,pendingState(pending))
                                checkNotNull(transport.openPendingReadback()).use {
                                    assertTrue("Negative control needs actual pending bytes",it.read()>=0)
                                    readPendingBytes=true
                                }
                                // Change the real Activity before storage visibility is requested.
                                scenario.onActivity { it.openProject(ProjectOpenRequest.Create(switchedId)) }
                                val deadline=SystemClock.elapsedRealtime()+15_000L
                                var switched=false
                                while(SystemClock.elapsedRealtime()<deadline && !switched) {
                                    scenario.onActivity { switched=it.activeDocument?.projectId==switchedId }
                                    if(!switched) SystemClock.sleep(50L)
                                }
                                assertTrue("Studio did not open the second project",switched)
                                assertEquals(1,pendingState(pending))
                                return checkNotNull(transport.openPendingReadback())
                            }
                            override fun commit() { visibilityRequests++; transport.commit() }
                            override fun abort() { aborts++; transport.abort() }
                        }
                    }
                    assertEquals(VideoStage.CANCELLED,rejected.state.stage)
                    assertEquals(0L,rejected.bytesPublished)
                    assertFalse(rejected.destinationCleanupFailed || rejected.scratchCleanupFailed)
                    assertEquals(0,visibilityRequests)
                    assertEquals(1,aborts)
                    assertTrue(readPendingBytes && scratch.listFiles()!!.isEmpty())
                    assertNull(pendingState(checkNotNull(staleRow)))
                } finally {
                    staleRow?.let { if(pendingState(it)!=null) assertEquals(1,resolver.delete(it,null,null)) }
                }
                assertEquals(document,(store.load(id).get(10,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value)
                File(evidence,"receipt.txt").writeText(
                    "cancelledAfterSubmitted=12\ncancelledAfterMuxed=$drained\n" +
                        "cancelledOutputAbsent=true\nprivateScratchClean=true\n" +
                        "retryFrames=30\natomicPrivatePublication=true\nstudioDocumentUnchanged=true\n" +
                        "deferredDrainTimeoutWasFailure=true\nretryBlockedDuringNativeDrain=true\n" +
                        "deferredNativeReleaseCompleted=true\n" +
                        "realProjectSwitchRolledBackPendingBytes=true\n" +
                        "appGalleryVisibleFrames=30\nappGalleryExactReadback=true\nappGallerySyntheticRowRemoved=true\n" +
                        "appGalleryStaleProjectRolledBack=true\nappGalleryPipelineMs=$galleryPipelineMs\n" + destinationReceipt
                )
            }
        } finally {
            try { store.delete(id).get(15,TimeUnit.SECONDS) }
            finally { store.delete(switchedId).get(15,TimeUnit.SECONDS) }
        }
    }

    /** Independent full-size portrait gate, without exposing a public video button. */
    @Test fun studioFullHdPortraitGalleryCancellationLeavesNoOutputAndFreshRetryKeepsExactMotion() {
        if(Build.VERSION.SDK_INT<29) throw AssertionError("Studio portrait destination gate requires scoped MediaStore")
        val id="test-portrait-"+UUID.randomUUID()
        val quality=VideoOutput(VideoQuality.FULL_HD,VideoFraming.PORTRAIT)
        assertEquals(1080,quality.size.width)
        assertEquals(1920,quality.size.height)
        val store=ProjectStore.get(context)
        val resolver=context.contentResolver
        val evidence=File(context.cacheDir,"studio-motion-full-hd-portrait").apply {
            if(exists()) check(deleteRecursively())
            check(mkdir())
        }
        val scratch=File(evidence,"stage").apply { check(mkdir()) }
        try {
            val intent=Intent(context,MainActivity::class.java).putExtra("studio_test_project",id)
            ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                awaitStudio(scenario)
                val imported=store.importPhotoStream { markerPng().inputStream() }.get(15L,TimeUnit.SECONDS)
                var adopted=false
                lateinit var document:ProjectDocument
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
                } finally { if(!adopted) store.release(imported) }
                assertEquals(2,checkNotNull(document.scene.motion).keyframes.size)
                assertEquals(1_000_000L,document.scene.motion?.durationUs)
                store.flush(id).get(10L,TimeUnit.SECONDS).getOrThrow()
                assertEquals(document,(store.load(id).get(10L,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value)
                fun authorize():ProjectMotionExport {
                    var job:ProjectMotionExport?=null
                    scenario.onActivity { job=it.authorizeDormantMotionExport(quality) }
                    return checkNotNull(job)
                }

                val job=authorize()
                var cancelledRow:Uri?=null
                var pendingBytes=0L
                var aborts=0
                var visibilityRequests=0
                try {
                    val stopped=job.run(context,scratch) {
                        val destination=MotionGalleryDestination.open(context)
                        val row=destination.uri.also { cancelledRow=it }
                        object:StagedMotionExport.PendingDestination by destination {
                            override fun openPendingReadback():InputStream? {
                                assertEquals(1,pendingState(row))
                                // Require actual closed, container-shaped bytes from the provider
                                // before requesting cancellation at the app's authorization boundary.
                                checkNotNull(resolver.openFileDescriptor(row,"r")).use { fd ->
                                    pendingBytes=fd.statSize
                                    assertTrue(pendingBytes in 12L..8_388_608L)
                                }
                                checkNotNull(destination.openPendingReadback()).use { input ->
                                    val header=ByteArray(8)
                                    java.io.DataInputStream(input).readFully(header)
                                    assertEquals("ftyp",String(header,4,4,Charsets.US_ASCII))
                                }
                                scenario.onActivity { assertTrue(job.cancel()) }
                                return destination.openPendingReadback()
                            }
                            override fun commit() { visibilityRequests++; destination.commit() }
                            override fun abort() { aborts++; destination.abort() }
                        }
                    }
                    assertEquals(VideoStage.CANCELLED,stopped.state.stage)
                    assertEquals(30L,stopped.state.submitted)
                    assertEquals(0L,stopped.bytesPublished)
                    assertFalse(stopped.scratchCleanupFailed || stopped.destinationCleanupFailed)
                    assertEquals(0,visibilityRequests)
                    assertEquals(1,aborts)
                    assertNull(pendingState(checkNotNull(cancelledRow)))
                    assertTrue(scratch.listFiles()!!.isEmpty())
                } finally {
                    cancelledRow?.let { row ->
                        if(pendingState(row)!=null) assertEquals(1,resolver.delete(row,null,null))
                    }
                }

                val retry=authorize()
                val start=SystemClock.elapsedRealtime()
                val published=retry.runToGallery(context,scratch)
                val retryMs=SystemClock.elapsedRealtime()-start
                val visible=checkNotNull(published.confirmedUri)
                val actual=File(evidence,"gallery.mp4")
                try {
                    assertNotEquals(cancelledRow,visible)
                    assertEquals(VideoStage.SUCCEEDED,published.transfer.state.stage)
                    assertEquals(30L,published.transfer.state.submitted)
                    assertFalse(published.transfer.scratchCleanupFailed || published.transfer.destinationCleanupFailed)
                    assertEquals(0,pendingState(visible))
                    val expected=published.transfer.bytesPublished
                    assertTrue(expected in 12L..8_388_608L)
                    checkNotNull(resolver.openInputStream(visible)).use { input ->
                        actual.outputStream().use { out ->
                            val block=ByteArray(64*1024)
                            var left=expected
                            while(left>0L) {
                                val read=input.read(block,0,minOf(left,block.size.toLong()).toInt())
                                assertTrue(read>0)
                                out.write(block,0,read)
                                left-=read
                            }
                            assertEquals(-1,input.read())
                        }
                    }
                    assertEquals(expected,actual.length())
                    assertFalse(retry.cancel()) // Nothing can revoke an already-published exact row.
                } finally {
                    assertEquals(1,resolver.delete(visible,null,null))
                    assertNull(pendingState(visible))
                }
                assertTrue(scratch.listFiles()!!.isEmpty())
                scenario.onActivity { assertEquals(document,it.activeDocument) }
                assertEquals(document,(store.load(id).get(10L,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value)
                File(evidence,"receipt.txt").writeText(
                    "profile=full-hd-portrait\nsubmittedBeforeCancel=30\n" +
                        "cancelledPendingBytes=$pendingBytes\nvisibilityRequestsOnCancel=0\n" +
                        "pendingRollbacks=1\nconfirmedBytes=${actual.length()}\n" +
                        "retryGalleryMs=$retryMs\nprivateScratchClean=true\n" +
                        "originalDocumentUnchanged=true\nsyntheticGalleryRowRemoved=true\n"
                )
            }
        } finally { store.delete(id).get(15L,TimeUnit.SECONDS) }
    }

    /** Real WindowManager focus loss, while the same Studio Activity stays resumed. */
    @Test fun losingTheStudioWindowWhileResumedRollsBackVerifiedPendingMotion() {
        if(Build.VERSION.SDK_INT<29) throw AssertionError("Studio foreground gate requires scoped MediaStore")
        val id="test-foreground-"+UUID.randomUUID()
        val quality=VideoOutput(VideoQuality.HD,VideoFraming.LANDSCAPE)
        val store=ProjectStore.get(context)
        val resolver=context.contentResolver
        val stage=Files.createTempDirectory(context.cacheDir.toPath(),"studio-foreground-").toFile()
        try {
            val intent=Intent(context,MainActivity::class.java).putExtra("studio_test_project",id)
            ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                awaitStudio(scenario)
                lateinit var snapshot:ProjectDocument
                lateinit var job:ProjectMotionExport
                scenario.onActivity {
                    assertTrue(it.hasWindowFocus())
                    assertEquals(Lifecycle.State.RESUMED,it.lifecycle.currentState)
                    it.selectComposition(StudioComposition.FRONT)
                    it.addMotionPose()
                    it.updateMotionSegment(0L,1_000_000L,MotionEase.LINEAR)
                    it.selectComposition(StudioComposition.HERO)
                    it.addMotionPose()
                    it.updateMotionSegment(0L,0L,MotionEase.LINEAR)
                    snapshot=checkNotNull(it.activeDocument)
                    job=checkNotNull(it.authorizeDormantMotionExport(quality))
                }
                store.flush(id).get(10L,TimeUnit.SECONDS).getOrThrow()

                var covering:Dialog?=null
                var row:Uri?=null
                var observedFocusLoss=false
                var rollbacks=0
                var visibilityRequests=0
                try {
                    val receipt=job.run(context,stage) {
                        val destination=MotionGalleryDestination.open(context)
                        val pending=destination.uri.also { row=it }
                        object:StagedMotionExport.PendingDestination by destination {
                            override fun openPendingReadback():InputStream? {
                                assertEquals(1,pendingState(pending))
                                checkNotNull(destination.openPendingReadback()).use {
                                    assertTrue("Real codec and MediaStore must have produced pending bytes",it.read()>=0)
                                }
                                scenario.onActivity { activity ->
                                    covering=Dialog(activity).apply {
                                        setContentView(TextView(activity).apply {
                                            text="Synthetic competing Studio window"
                                            setPadding(24,24,24,24)
                                        })
                                        show()
                                    }
                                }
                                awaitStudioWindow(scenario) { activity ->
                                    assertEquals(Lifecycle.State.RESUMED,activity.lifecycle.currentState)
                                    val focused=checkNotNull(covering?.window).decorView.hasWindowFocus()
                                    if(!focused || activity.hasWindowFocus()) false
                                    else {
                                        assertNull(activity.authorizeDormantMotionExport(quality))
                                        true
                                    }
                                }
                                observedFocusLoss=true
                                return destination.openPendingReadback()
                            }
                            override fun commit() { visibilityRequests++; destination.commit() }
                            override fun abort() { rollbacks++; destination.abort() }
                        }
                    }
                    assertEquals(VideoStage.CANCELLED,receipt.state.stage)
                    assertTrue(observedFocusLoss)
                    assertEquals(30L,receipt.state.submitted)
                    assertEquals(0L,receipt.bytesPublished)
                    assertFalse(receipt.scratchCleanupFailed || receipt.destinationCleanupFailed)
                    assertEquals(0,visibilityRequests)
                    assertEquals(1,rollbacks)
                    assertNull(pendingState(checkNotNull(row)))
                } finally {
                    scenario.onActivity { covering?.dismiss() }
                    row?.let { if(pendingState(it)!=null) assertEquals(1,resolver.delete(it,null,null)) }
                }
                awaitStudioWindow(scenario) { it.hasWindowFocus() }
                scenario.onActivity {
                    assertEquals(snapshot,it.activeDocument)
                    assertTrue(checkNotNull(it.authorizeDormantMotionExport(quality)).cancel())
                }
                assertEquals(snapshot,(store.load(id).get(10L,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value)
                assertTrue(stage.listFiles()!!.isEmpty())
            }
        } finally {
            try { store.delete(id).get(15L,TimeUnit.SECONDS) }
            finally { assertTrue(stage.deleteRecursively()) }
        }
    }

    private fun awaitStudioWindow(scenario:ActivityScenario<MainActivity>,condition:(MainActivity)->Boolean) {
        val deadline=SystemClock.elapsedRealtime()+8_000L
        while(SystemClock.elapsedRealtime()<deadline) {
            var accepted=false
            scenario.onActivity { accepted=condition(it) }
            if(accepted) return
            SystemClock.sleep(40L)
        }
        error("Studio did not make the expected real window focus transition")
    }

    /** Pause only after this real MediaCodec/MediaMuxer emitted a sample. A forced
     * timeout cannot masquerade as clean cancellation, free early or open another codec.
     */
    private fun verifyDeferredRetirement(plan:VideoExportPlan,scratch:File,output:File,screen:ScreenPixels) {
        val paused=CountDownLatch(1)
        val resume=CountDownLatch(1)
        val armPause=AtomicBoolean()
        val job=StagedMotionExport(plan)
        lateinit var encoder:StudioMotionEncoder
        try {
            val result=assertThrows(IllegalStateException::class.java) {
                job.run(scratch,{ stage,export,checkpoint ->
                    encoder=StudioMotionEncoder(context,stage,export,checkpoint,screen,
                        retireTimeoutMillis=150L,beforeDequeue={
                            if(armPause.get()) {
                                paused.countDown()
                                check(resume.await(30,TimeUnit.SECONDS)) { "Timed native drain was not unblocked by the test" }
                            }
                        })
                    object:StagedMotionExport.Encoder by encoder {
                        override fun frame(index:Long,ptsUs:Long,rig:CameraRig) {
                            encoder.frame(index,ptsUs,rig)
                            if(index==11L) {
                                assertTrue(awaitMuxedSample(encoder)>0)
                                armPause.set(true)
                                assertTrue("Drain did not enter the bounded test stall",paused.await(10,TimeUnit.SECONDS))
                                assertTrue(job.requestCancel())
                            }
                        }
                    }
                },{ _,_,_ -> error("Timed-out motion reached inspection") },{
                    error("Timed-out motion reached publication")
                })
            }
            assertEquals("Motion export cleanup failed during cancellation",result.message)
            assertTrue(result.cause!!.suppressed.any { it is MotionDrainRetirement.Pending })
            assertEquals(VideoStage.FAILED,job.state.stage)
            assertFalse(output.exists())
            assertTrue(scratch.listFiles()!!.isEmpty())
            val probe=StagedMotionExport(plan)
            val denied=assertThrows(IllegalStateException::class.java) {
                probe.run(scratch,{ file,export,checkpoint -> StudioMotionEncoder(context,file,export,checkpoint,screen) },
                    { _,_,_ -> error("Retry acquired encoder while real drain is live") },
                    { error("Busy retry reached publication") })
            }
            assertEquals("Previous motion encoder has not retired",denied.message)
            assertEquals(VideoStage.FAILED,probe.state.stage)
            assertTrue(scratch.listFiles()!!.isEmpty())
        } finally { resume.countDown() }
        encoder.awaitRetirement(20_000L)
        assertFalse(output.exists())
        assertTrue(scratch.listFiles()!!.isEmpty())
    }

    private fun awaitMuxedSample(encoder:StudioMotionEncoder):Long {
        val deadline=SystemClock.elapsedRealtime()+15_000L
        while(SystemClock.elapsedRealtime()<deadline) {
            val count=encoder.encodedSamples
            if(count>0L) return count
            SystemClock.sleep(10L)
        }
        error("No genuine muxed sample before cancellation")
    }

    private enum class GalleryFault { PARTIAL_WRITE,CANCEL_PENDING,LOST_REPLY,LOST_REPLY_AND_READBACK }

    /** Use the real API 29+ provider and the exact Studio-produced MP4 without
     * adding a shipping Gallery destination. Each case owns a new synthetic row.
     */
    @RequiresApi(29)
    private fun verifyDisposableGallery(plan:VideoExportPlan,scratch:File,verifiedVideo:File):String {
        val resolver=context.contentResolver
        val byteSize=verifiedVideo.length()
        require(byteSize in 1L..4_000_000L) // Fixed one-second test fixture, never owner media.
        val expected=verifiedVideo.readBytes()
        assertEquals(byteSize,expected.size.toLong())
        fun requireExact(input:InputStream) = input.use {
            val buffer=ByteArray(64*1024)
            var offset=0
            while(offset<expected.size) {
                val count=it.read(buffer,0,minOf(buffer.size,expected.size-offset))
                assertTrue("Provider readback ended before the verified clip",count>0)
                assertTrue("Provider altered the verified clip", (0 until count).all { i -> buffer[i]==expected[offset+i] })
                offset+=count
            }
            assertEquals(-1,it.read())
        }
        for (fault in GalleryFault.entries) {
            val job=StagedMotionExport(plan)
            var row:Uri?=null
            var writeFaultObserved=false
            var sawPendingBytes=false
            var commitCount=0
            var abortCount=0
            var closeCount=0
            fun run()=job.run(scratch,{ file,_,checkpoint ->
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
                val transport=MotionGalleryDestination.open(context)
                val item=transport.uri.also { row=it }
                object:StagedMotionExport.PendingDestination by transport {
                    override fun openOutput() = transport.openOutput().let { output ->
                        if(fault!=GalleryFault.PARTIAL_WRITE) output
                        else object:FilterOutputStream(output) {
                            override fun write(data:ByteArray,offset:Int,length:Int) {
                                assertTrue(length>0)
                                out.write(data,offset,minOf(length,256))
                                out.flush()
                                writeFaultObserved=true
                                throw IOException("Injected partial write to an actual pending video")
                            }
                        }
                    }
                    override fun openPendingReadback():InputStream? {
                        assertEquals(1,pendingState(item))
                        requireExact(checkNotNull(transport.openPendingReadback()))
                        sawPendingBytes=true
                        if(fault==GalleryFault.CANCEL_PENDING) assertTrue(job.requestCancel())
                        return transport.openPendingReadback()
                    }
                    override fun commit() {
                        assertEquals(1,pendingState(item))
                        commitCount++
                        transport.commit()
                        assertThrows(IllegalStateException::class.java) { transport.abort() }
                        assertEquals(0,pendingState(item))
                        throw IOException("Injected lost acknowledgement after the real visibility update")
                    }
                    override fun openPublishedReadback() =
                        if (fault==GalleryFault.LOST_REPLY_AND_READBACK) null
                        else transport.openPublishedReadback()

                    override fun abort() {
                        assertEquals(0,commitCount)
                        assertEquals(1,pendingState(item))
                        if(fault==GalleryFault.PARTIAL_WRITE)
                            checkNotNull(resolver.openInputStream(item)).use {
                                assertTrue("Negative control must leave real bytes before rollback",it.read()>=0)
                            }
                        abortCount++
                        transport.abort()
                        assertNull(pendingState(item))
                    }
                    override fun close() { closeCount++; transport.close() }
                }
            })
            try {
                if(fault==GalleryFault.PARTIAL_WRITE) {
                    val thrown=assertThrows(IOException::class.java) { run() }
                    assertEquals("Injected partial write to an actual pending video",thrown.message)
                    assertEquals(0,thrown.suppressed.size)
                    assertEquals(VideoStage.FAILED,job.state.stage)
                    assertTrue(writeFaultObserved)
                } else {
                    val receipt=run()
                    val expectedStage=when(fault) {
                        GalleryFault.CANCEL_PENDING -> VideoStage.CANCELLED
                        GalleryFault.LOST_REPLY -> VideoStage.SUCCEEDED
                        GalleryFault.LOST_REPLY_AND_READBACK -> VideoStage.PUBLICATION_UNCONFIRMED
                    }
                    assertEquals(expectedStage,receipt.state.stage)
                    assertEquals(if(fault==GalleryFault.LOST_REPLY) verifiedVideo.length() else 0L,receipt.bytesPublished)
                    assertTrue(sawPendingBytes)
                    assertFalse(receipt.destinationCleanupFailed || receipt.scratchCleanupFailed)
                }
                assertEquals(1,closeCount)
                assertTrue(scratch.listFiles()!!.isEmpty())
                val item=checkNotNull(row)
                if (fault==GalleryFault.CANCEL_PENDING || fault==GalleryFault.PARTIAL_WRITE) {
                    assertEquals(0,commitCount)
                    assertEquals(1,abortCount)
                    assertNull(pendingState(item))
                } else {
                    assertEquals(1,commitCount)
                    assertEquals(0,abortCount)
                    assertEquals(0,pendingState(item))
                    requireExact(checkNotNull(resolver.openInputStream(item)))
                }
            } finally {
                row?.let {
                    if (pendingState(it)!=null) assertEquals(1,resolver.delete(it,null,null))
                    assertNull(pendingState(it))
                }
            }
        }
        var raceReached=false
        val raced=MotionGalleryDestination.open(context) { item ->
            assertEquals(1,pendingState(item))
            // The competing owner is this test, not a recipient or outside app.
            // Publish the same synthetic clip in the exact check/delete gap.
            assertEquals(1,resolver.update(item,android.content.ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING,0)
            },null,null))
            assertEquals(0,pendingState(item))
            raceReached=true
        }
        try {
            raced.openOutput().use { out -> verifiedVideo.inputStream().use { it.copyTo(out) } }
            requireExact(checkNotNull(raced.openPendingReadback()))
            val rejected=assertThrows(IOException::class.java) { raced.abort() }
            assertEquals("Refusing to remove a visible video",rejected.message)
            assertTrue("The ownership transition must occur after abort's advisory check",raceReached)
            assertEquals(0,pendingState(raced.uri))
            requireExact(checkNotNull(resolver.openInputStream(raced.uri)))
        } finally {
            try { raced.close() } finally {
                if(pendingState(raced.uri)!=null) assertEquals(1,resolver.delete(raced.uri,null,null))
                assertNull(pendingState(raced.uri))
            }
        }
        return "mediaStoreLostReplyRecovered=true\nmediaStoreRoundTripExact=true\nmediaStoreSyntheticRowRemoved=true\n" +
            "mediaStorePartialWriteRolledBack=true\nmediaStorePendingCancellationRolledBack=true\n" +
            "mediaStoreUnconfirmedDidNotDelete=true\nmediaStoreRollbackPreservedNowVisibleBytes=true\n"
    }

    private fun pendingState(uri:Uri):Int? =
        checkNotNull(context.contentResolver.query(uri,arrayOf(MediaStore.Video.Media.IS_PENDING),null,null,null)).use {
            if (!it.moveToFirst()) null
            else it.getInt(0).also { state -> assertTrue(state==0 || state==1); assertFalse(it.moveToNext()) }
        }

    private fun awaitStudio(scenario: ActivityScenario<MainActivity>) {
        val deadline=SystemClock.elapsedRealtime()+20_000L
        while (SystemClock.elapsedRealtime()<deadline) {
            var ready=false
            scenario.onActivity { ready=it.hasWindowFocus() && it.activeDocument!=null &&
                (it.studioViewport?.submittedFrameCount ?: 0L)>0L }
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
