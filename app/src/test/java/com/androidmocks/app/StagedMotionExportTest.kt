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
    private class Sink(
        val alterPending:(ByteArray)->ByteArray?={ it },
        val alterVisible:(ByteArray)->ByteArray?={ it },
        val commitReplyLost:Boolean=false,
        val definiteProviderFault:Boolean=false,
        val closeFailed:Boolean=false,
        val abortFailed:Boolean=false,
        val onPendingRead:()->Unit={},
        val onCommit:()->Unit={},
    ): StagedMotionExport.PendingDestination {
        val bytes=ByteArrayOutputStream()
        var visible:ByteArray?=null
        var closed=false
        var aborted=false
        var commits=0
        override fun openOutput():OutputStream=bytes
        override fun openPendingReadback():InputStream? {
            check(visible==null)
            onPendingRead()
            return alterPending(bytes.toByteArray())?.inputStream()
        }
        override fun commit() {
            commits++
            onCommit()
            if(definiteProviderFault) throw IOException("no destination space")
            visible=bytes.toByteArray()
            if(commitReplyLost) throw IOException("lost acknowledgement")
        }
        override fun openPublishedReadback()=visible?.let(alterVisible)?.inputStream()
        override fun abort() {
            check(commits==0)
            aborted=true
            if(abortFailed) throw IOException("provider pending deletion")
        }
        override fun close() {
            closed=true
            if(closeFailed) throw IOException("provider handle cleanup")
        }
    }
    private fun encoder(file:File,onFrame:(Long,Long,CameraRig)->Unit={_,_,_->}) =
        object:StagedMotionExport.Encoder {
            val out=file.outputStream()
            override fun frame(index:Long,ptsUs:Long,rig:CameraRig) { onFrame(index,ptsUs,rig); out.write(index.toInt()) }
            override fun finish() { out.flush() }
            override fun close() { out.close() }
        }
    private fun sourceDocument():ProjectDocument =
        ProjectDocument.empty("studio").edit(scene=plan.scene.withStudioRig(home))

    private fun activeAuthority(requiresTopResumed:Boolean=true) =
        MotionExportAuthority(requiresTopResumed).apply {
            onResume(hasWindowFocus=true)
            if(requiresTopResumed) onTopResumed(true)
        }

    @Test fun multiResumeAloneCannotIssueAndTopGainCannotRestoreAnOldTicket() {
        val authority=MotionExportAuthority(requiresTopResumed=true)
        val doc=sourceDocument()
        val editor=ProjectEditorSession(doc.projectId,doc.revision)
        fun issue()=authority.issue(editor,doc,plan.output)
        assertNull(issue())
        authority.onResume(hasWindowFocus=true)
        assertNull(issue()) // Same resumed, focused window; system top owner is still elsewhere.
        authority.onTopResumed(true)
        val old=requireNotNull(issue())
        authority.onTopResumed(false)
        assertFalse(old.isCurrent())
        assertFalse(old.claimPublication())
        assertNull(issue())
        authority.onTopResumed(true)
        assertFalse(old.isCurrent())
        assertFalse(old.claimPublication())
        val fresh=requireNotNull(issue())
        authority.leaveForeground()
        assertFalse(fresh.isCurrent())
        authority.onResume(hasWindowFocus=true)
        assertNull(issue()) // Resume must not reuse the old top-resumed callback.
        authority.onTopResumed(true)
        assertTrue(requireNotNull(issue()).claimPublication())
        assertFalse(fresh.claimPublication())
    }

    @Test fun aDifferentWindowRevokesIssuedWorkEvenIfStudioStaysTopAndResumed()=inTemp { dir ->
        val doc=sourceDocument()
        val editor=ProjectEditorSession(doc.projectId,doc.revision)
        for(requiresTop in listOf(false,true)) {
            val authority=activeAuthority(requiresTop)
            fun issue()=authority.issue(editor,doc,plan.output)
            val ticket=requireNotNull(issue())
            val sink=Sink(onPendingRead={
                authority.onWindowFocus(false)
                assertNull(issue())
                authority.onWindowFocus(true)
                assertFalse(ticket.isCurrent())
            })
            val receipt=StagedMotionExport(plan,ticket).run(dir,{f,_,_->encoder(f)},
                {_,_,_->StagedMotionExport.Inspection(3,3)},{sink})
            assertEquals(VideoStage.CANCELLED,receipt.state.stage)
            assertEquals(0L,receipt.bytesPublished)
            assertEquals(0,sink.commits)
            assertTrue(sink.aborted && sink.closed)
            assertTrue(dir.listFiles()!!.isEmpty())
            assertTrue(requireNotNull(issue()).claimPublication())
        }
    }

    @Test fun legacyDurationCannotAuthorizeAnEmptyMotionTimeline() {
        val original=ProjectDocument.empty("studio")
        val noTimeline=original.edit(scene=original.scene.copy(durationUs=1_000_000L))
        assertThrows(IllegalArgumentException::class.java) {
            activeAuthority().issue(ProjectEditorSession(noTimeline.projectId,noTimeline.revision),noTimeline,plan.output)
        }
        val actual=sourceDocument()
        assertEquals(0L,actual.scene.durationUs)
        assertTrue(requireNotNull(activeAuthority().issue(ProjectEditorSession(actual.projectId,actual.revision),actual,plan.output)).isCurrent())
    }

    @Test fun openingTheSameProjectInANewEditorNeverResurrectsAnOldTicket()=inTemp { dir ->
        val authority=activeAuthority()
        val doc=sourceDocument()
        val first=ProjectEditorSession(doc.projectId,doc.revision)
        val ticket=requireNotNull(authority.issue(first,doc,plan.output))
        authority.retainOnly(first,doc.copy()) // Ordinary observation of identical state is harmless.
        assertTrue(ticket.isCurrent())
        val reopened=ProjectEditorSession(doc.projectId,doc.revision)
        authority.retainOnly(reopened,doc)
        val newTicket=requireNotNull(authority.issue(reopened,doc,plan.output))
        assertFalse(ticket.revoke())
        assertTrue(newTicket.isCurrent())
        val receipt=StagedMotionExport(plan,ticket).run(dir,
            {_,_,_->error("stale editor must not open encoder")},
            {_,_,_->error("stale editor must not inspect")},
            {error("stale editor must not choose destination")})
        assertEquals(VideoStage.CANCELLED,receipt.state.stage)
        assertFalse(ticket.claimPublication())
        assertTrue(newTicket.isCurrent())
    }

    @Test fun mediaRevisionChangeDuringPendingReadAbortsWithoutPublishing()=inTemp { dir ->
        val authority=activeAuthority()
        val doc=sourceDocument()
        val owner=ProjectEditorSession(doc.projectId,doc.revision)
        val ticket=requireNotNull(authority.issue(owner,doc,plan.output))
        val sink=Sink(onPendingRead={
            val replacement=ProjectMedia("a".repeat(64),"image/png",16,32,124L)
            authority.retainOnly(owner,doc.edit(screenMedia=replacement))
        })
        val receipt=StagedMotionExport(plan,ticket).run(dir,{f,_,_->encoder(f)},
            {_,_,_->StagedMotionExport.Inspection(3,3)},{sink})
        assertEquals(VideoStage.CANCELLED,receipt.state.stage)
        assertEquals(0L,receipt.bytesPublished)
        assertTrue(sink.aborted && sink.closed)
        assertEquals(0,sink.commits)
    }

    @Test fun revocationAtTheCommitBoundaryWinsEvenAfterPendingReadback()=inTemp { dir ->
        val authority=activeAuthority()
        val doc=sourceDocument()
        val ticket=requireNotNull(authority.issue(ProjectEditorSession(doc.projectId,doc.revision),doc,plan.output))
        val boundary=object:StagedMotionExport.SourceAuthorization by ticket {
            override fun claimPublication():Boolean {
                assertTrue(ticket.isCurrent())
                authority.onTopResumed(false)
                return ticket.claimPublication()
            }
        }
        val sink=Sink()
        val receipt=StagedMotionExport(plan,boundary).run(dir,{f,_,_->encoder(f)},
            {_,_,_->StagedMotionExport.Inspection(3,3)},{sink})
        assertEquals(VideoStage.CANCELLED,receipt.state.stage)
        assertEquals(0L,receipt.bytesPublished)
        assertTrue(sink.aborted && sink.closed)
        assertEquals(0,sink.commits)
    }

    @Test fun switchingAfterAnAuthorizedCommitStartsCannotDeleteOrRepeatThatOutput()=inTemp { dir ->
        val authority=activeAuthority()
        val doc=sourceDocument()
        val ticket=requireNotNull(authority.issue(ProjectEditorSession(doc.projectId,doc.revision),doc,plan.output))
        val sink=Sink(onCommit={
            authority.onWindowFocus(false)
            assertFalse(ticket.revoke())
            assertFalse(ticket.claimPublication())
        })
        val receipt=StagedMotionExport(plan,ticket).run(dir,{f,_,_->encoder(f)},
            {_,_,_->StagedMotionExport.Inspection(3,3)},{sink})
        assertEquals(VideoStage.SUCCEEDED,receipt.state.stage)
        assertEquals(3L,receipt.bytesPublished)
        assertEquals(1,sink.commits)
        assertFalse(sink.aborted)
        assertArrayEquals(byteArrayOf(0,1,2),sink.visible)
    }

    @Test fun actualFileFlowChecksExactRigTimeAndSingleCommit() = inTemp { dir ->
        val job=StagedMotionExport(plan); val sink=Sink()
        val receipt=job.run(dir,{f,_,_->encoder(f){i,pts,rig ->
            assertEquals(listOf(0L,33_333L,66_666L)[i.toInt()],pts)
            assertEquals(motion.evaluate(pts),rig)
        }},{f,_,_->assertArrayEquals(byteArrayOf(0,1,2),f.readBytes());StagedMotionExport.Inspection(3,3)},
            {assertTrue(job.state.canCancel); sink})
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
        val job=StagedMotionExport(plan)
        val sink=Sink(closeFailed=true,onCommit={assertFalse(job.requestCancel())})
        val r=job.run(dir,{f,_,_->encoder(f)},{_,_,_->StagedMotionExport.Inspection(3,3)},{sink})
        assertEquals(1,sink.commits);assertEquals(VideoStage.SUCCEEDED,r.state.stage)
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

    @Test fun rejectedVerificationNeverAllocatesDestination()=inTemp { dir ->
        for(mode in listOf("length","frames","codec")) {
            val job=StagedMotionExport(plan)
            assertThrows(Exception::class.java) {
                job.run(dir,{f,_,_->encoder(f){_,_,_->if(mode=="codec") throw IOException("codec died")}},
                    {_,_,_->StagedMotionExport.Inspection(if(mode=="frames")2 else 3,if(mode=="length")4 else 3)},
                    {error("unsafe destination allocation")})
            }
            assertEquals(VideoStage.FAILED,job.state.stage)
        }
    }

    @Test fun noPendingReadbackOrCorruptionFailsBeforeVisibilityAndAborts()=inTemp { dir ->
        val badProviders:List<(ByteArray)->ByteArray?> = listOf(
            { null }, { it.copyOf(2) }, { it+0 }, { byteArrayOf(0,9,2) }
        )
        for(alter in badProviders) {
            val job=StagedMotionExport(plan)
            val sink=Sink(alterPending=alter)
            assertThrows(IllegalStateException::class.java) {
                job.run(dir,{f,_,_->encoder(f)},{_,_,_->StagedMotionExport.Inspection(3,3)},{sink})
            }
            assertTrue(sink.closed && sink.aborted)
            assertEquals(0,sink.commits)
            assertNull(sink.visible)
            assertEquals(VideoStage.FAILED,job.state.stage)
        }
    }

    @Test fun pendingWriteCancellationAbortsAndNeverCrossesVisibilityBoundary()=inTemp { dir ->
        val job=StagedMotionExport(plan)
        val atRead=CountDownLatch(1)
        val resume=CountDownLatch(1)
        val receipt=AtomicReference<Any>()
        val sink=Sink(onPendingRead={ atRead.countDown(); check(resume.await(5,TimeUnit.SECONDS)) })
        val worker=Thread {
            try { receipt.set(job.run(dir,{f,_,_->encoder(f)},{_,_,_->StagedMotionExport.Inspection(3,3)},{sink})) }
            catch(error:Throwable) { receipt.set(error) }
        }
        worker.start()
        try {
            assertTrue(atRead.await(5,TimeUnit.SECONDS))
            assertEquals(VideoStage.WRITING_PENDING,job.state.stage)
            assertTrue(job.requestCancel())
        } finally { resume.countDown(); worker.join(6000) }
        assertFalse(worker.isAlive)
        assertTrue(sink.closed && sink.aborted)
        assertEquals(0,sink.commits)
        assertNull(sink.visible)
        assertEquals(VideoStage.CANCELLED,(receipt.get() as StagedMotionExport.Receipt).state.stage)
    }

    @Test fun cancelledPendingWriteDoesNotHideFailedAbort()=inTemp { dir ->
        val job=StagedMotionExport(plan)
        val sink=Sink(abortFailed=true,onPendingRead={assertTrue(job.requestCancel())})
        val failure=assertThrows(IllegalStateException::class.java) {
            job.run(dir,{f,_,_->encoder(f)},{_,_,_->StagedMotionExport.Inspection(3,3)},{sink})
        }
        assertEquals("provider pending deletion",failure.cause!!.suppressed.single().message)
        assertEquals(VideoStage.FAILED,job.state.stage)
        assertTrue(sink.closed && sink.aborted)
        assertEquals(0,sink.commits)
    }

    @Test fun lostCommitReplyResolvesOnlyFromExactVisibleReadback()=inTemp { dir ->
        for (canRead in listOf(true,false)) {
            val job=StagedMotionExport(plan)
            val sink=Sink(commitReplyLost=true,alterVisible={if(canRead) it else null})
            val receipt=job.run(dir,{f,_,_->encoder(f)},{_,_,_->StagedMotionExport.Inspection(3,3)},{sink})
            assertEquals(if(canRead) VideoStage.SUCCEEDED else VideoStage.PUBLICATION_UNCONFIRMED,receipt.state.stage)
            assertEquals(if(canRead) 3L else 0L,receipt.bytesPublished)
            assertFalse(job.requestCancel())
            assertTrue(sink.closed)
            assertFalse(sink.aborted)
            assertEquals(1,sink.commits)
            assertArrayEquals(byteArrayOf(0,1,2),sink.visible)
        }
    }

    @Test fun wrongVisibleBytesOrCommitFailureNeverInvitesRetryOrDeletion()=inTemp { dir ->
        for (sink in listOf(Sink(alterVisible={byteArrayOf(0,65,2)}),Sink(definiteProviderFault=true))) {
            val job=StagedMotionExport(plan)
            val receipt=job.run(dir,{f,_,_->encoder(f)},{_,_,_->StagedMotionExport.Inspection(3,3)},{sink})
            assertEquals(VideoStage.PUBLICATION_UNCONFIRMED,receipt.state.stage)
            assertEquals(0L,receipt.bytesPublished)
            assertEquals(1,sink.commits)
            assertTrue(sink.closed)
            assertFalse(sink.aborted)
            assertFalse(job.requestCancel())
        }
    }
}
