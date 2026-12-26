package com.androidmocks.app

import com.androidmocks.model.*
import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class StagedMotionExportTest {
    private val home=StudioDevice.PHONE.homeRig()
    private val motion=MotionTimeline(listOf(MotionKeyframe(home,0,100_000),MotionKeyframe(home.orbit(60.0,0.0),0,0)))
    private val plan=VideoExportPlan(Scene(motion=motion),VideoOutput(VideoQuality.HD,VideoFraming.SQUARE))
    private fun inTemp(block:(File)->Unit) {
        val dir=Files.createTempDirectory("motion-job").toFile()
        try { block(dir); assertTrue(dir.listFiles()!!.isEmpty()) } finally { dir.deleteRecursively() }
    }
    private class Sink(val fail:Boolean=false): StagedMotionExport.PendingDestination {
        val bytes=ByteArrayOutputStream()
        var visible:ByteArray?=null
        var closed=false
        override fun openOutput():OutputStream=bytes
        override fun commit() { if(fail) throw IOException("no destination space"); visible=bytes.toByteArray() }
        override fun close() { closed=true }
    }
    private fun encoder(file:File,onFrame:(Long,Long,CameraRig)->Unit={_,_,_->}) =
        object:StagedMotionExport.Encoder {
            val out=file.outputStream()
            override fun frame(index:Long,ptsUs:Long,rig:CameraRig) { onFrame(index,ptsUs,rig); out.write(index.toInt()) }
            override fun finish() { out.flush() }
            override fun close() { out.close() }
        }
    @Test fun actualFileFlowChecksExactRigTimeAndSingleCommit() = inTemp { dir ->
        val job=StagedMotionExport(plan); val sink=Sink()
        val receipt=job.run(dir,{f,_,_->encoder(f){i,pts,rig ->
            assertEquals(listOf(0L,33_333L,66_666L)[i.toInt()],pts)
            assertEquals(motion.evaluate(pts),rig)
        }},{f,_,_->assertArrayEquals(byteArrayOf(0,1,2),f.readBytes());StagedMotionExport.Inspection(3,3)},
            {assertFalse(job.requestCancel()); sink})
        assertTrue(sink.closed);assertArrayEquals(byteArrayOf(0,1,2),sink.visible)
        assertEquals(VideoStage.SUCCEEDED,receipt.state.stage);assertEquals(3L,receipt.bytesPublished)
        assertFalse(receipt.scratchCleanupFailed)
        assertThrows(IllegalStateException::class.java) { job.run(dir,{_,_,_->error("no")},{_,_,_->error("no")},{error("no")}) }
    }
    @Test fun cancelBeforeStartOrMidEncodeCannotAllocateDestination()=inTemp { dir ->
        for(before in listOf(true,false)) {
            val job=StagedMotionExport(plan);var opens=0
            if(before) assertTrue(job.requestCancel())
            val r=job.run(dir,{f,_,_-> opens++;encoder(f){i,_,_->if(i==1L) assertTrue(job.requestCancel())} },
                {_,_,_->error("no verification")},{error("no destination")})
            assertEquals(VideoStage.CANCELLED,r.state.stage);assertEquals(if(before) 0 else 1,opens)
            assertEquals(0L,r.bytesPublished);assertFalse(r.scratchCleanupFailed)
        }
    }
    @Test fun cancellationDuringVerificationWinsOverPublication()=inTemp { dir ->
        val job=StagedMotionExport(plan);val verifying=CountDownLatch(1);val resume=CountDownLatch(1)
        val outcome=AtomicReference<Any>()
        val worker=Thread {
            try { outcome.set(job.run(dir,{f,_,_->encoder(f)},{_,_,_->
                verifying.countDown();check(resume.await(5,TimeUnit.SECONDS));StagedMotionExport.Inspection(3,3)
            },{error("must not publish")})) } catch(e:Throwable) {outcome.set(e)}
        }
        worker.start()
        try { assertTrue(verifying.await(5,TimeUnit.SECONDS));assertTrue(job.requestCancel());assertFalse(job.requestCancel()) }
        finally { resume.countDown();worker.join(6000) }
        assertFalse(worker.isAlive);assertEquals(VideoStage.CANCELLED,(outcome.get() as StagedMotionExport.Receipt).state.stage)
    }
    @Test fun cleanupAfterCommitDoesNotInviteDuplicatePublication()=inTemp { dir ->
        val job=StagedMotionExport(plan);var commits=0
        val r=job.run(dir,{f,_,_->encoder(f)},{_,_,_->StagedMotionExport.Inspection(3,3)},{
            object:StagedMotionExport.PendingDestination {
                override fun openOutput()=ByteArrayOutputStream()
                override fun commit() { commits++ }
                override fun close() { throw IOException("provider handle cleanup") }
            }
        })
        assertEquals(1,commits);assertEquals(VideoStage.SUCCEEDED,r.state.stage)
        assertTrue(r.destinationCleanupFailed);assertEquals(3L,r.bytesPublished)
    }
    @Test fun failedEncoderTeardownIsNotAHealthyCancellation()=inTemp { dir ->
        val job=StagedMotionExport(plan)
        val ex=assertThrows(IllegalStateException::class.java) {
            job.run(dir,{_,_,_->
                object:StagedMotionExport.Encoder {
                    override fun frame(index:Long,ptsUs:Long,rig:CameraRig) { job.requestCancel() }
                    override fun finish() { error("not reached") }
                    override fun close() { throw IOException("muxer release") }
                }
            },{_,_,_->error("no verify")},{error("no destination")})
        }
        assertEquals(VideoStage.FAILED,job.state.stage)
        assertEquals("muxer release",ex.cause!!.suppressed.single().message)
    }
    @Test fun sameLengthReplacementCannotCommitVerifiedStage()=inTemp { dir ->
        val job=StagedMotionExport(plan)
        lateinit var stage:File
        val sink=Sink()
        assertThrows(IllegalStateException::class.java) {
            job.run(dir,{ f,_,_ -> stage=f;encoder(f) },
                { f,_,_ -> assertArrayEquals(byteArrayOf(0,1,2),f.readBytes());StagedMotionExport.Inspection(3,3) },
                {
                    stage.writeBytes(byteArrayOf(7,1,2))
                    sink
                })
        }
        assertTrue(sink.closed)
        assertNull(sink.visible)
        assertEquals(VideoStage.FAILED,job.state.stage)
    }

    @Test fun rejectedVerificationAndPublisherFailureLeaveNoVisibleOutput()=inTemp { dir ->
        for(mode in listOf("length","frames","publish","codec")) {
            val job=StagedMotionExport(plan);val sink=Sink(fail=true)
            assertThrows(Exception::class.java) {
                job.run(dir,{f,_,_->encoder(f){_,_,_->if(mode=="codec") throw IOException("codec died")}},
                    {_,_,_->StagedMotionExport.Inspection(if(mode=="frames")2 else 3,if(mode=="length")4 else 3)},
                    {assertEquals("publish",mode);sink})
            }
            assertEquals(VideoStage.FAILED,job.state.stage)
            assertEquals(mode=="publish",sink.closed);assertNull(sink.visible)
        }
    }
}
