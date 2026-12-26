package com.androidmocks.app

import com.androidmocks.model.CameraRig
import com.androidmocks.model.VideoExportPlan
import com.androidmocks.model.VideoJobState
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/**
 * One job; run() must execute on the renderer/encoder owner thread, never the Android UI thread.
 * No live viewport or picker URI escapes into this class. An adapter must hold its own source-media
 * lease for run's lifetime. Private staging is created per run, and a destination is not allocated
 * until the closed MP4 has passed its independent verifier. No wall-clock scheduling is used.
 */
internal class StagedMotionExport(private val plan:VideoExportPlan,private val authorization:SourceAuthorization?=null) {
    interface SourceAuthorization {
        fun isCurrent():Boolean
        /** Revoke and claim must linearize on the same lock. A claimed publication is irreversible. */
        fun claimPublication():Boolean
    }
    interface Encoder : Closeable {
        /** Return only once this image was actually accepted, otherwise throw. */
        fun frame(index: Long, ptsUs: Long, rig: CameraRig)
        /** Submit EOS and finish muxing. close() must retire all native work on failure, too. */
        fun finish()
    }
    interface PendingDestination : Closeable {
        /** Only an app-owned, freshly allocated destination may implement this contract.
         * close() releases handles only and must never delete; abort() is called only
         * before any commit attempt. Provider errors during commit may be ambiguous.
         */
        fun openOutput(): OutputStream
        fun openPendingReadback(): InputStream?
        fun commit()
        /** Return a stream only if this exact destination is confirmed visible. */
        fun openPublishedReadback(): InputStream?
        fun abort()
    }
    data class Inspection(val frames: Long, val bytes: Long)
    /** bytesPublished is the number of confirmed bytes, not a no-output guarantee when publication is unconfirmed. */
    data class Receipt(val state: VideoJobState, val bytesPublished: Long, val scratchCleanupFailed: Boolean,
                       val destinationCleanupFailed: Boolean)

    private val lock = Any()
    private var started = false
    private var cancelRequested = false
    @Volatile var state = VideoJobState.create(plan.frameCount)
        private set

    fun requestCancel(): Boolean = synchronized(lock) {
        if (!state.canCancel || cancelRequested || authorization?.isCurrent()==false) false
        else { cancelRequested=true; true }
    }

    private class Cancelled : Exception()
    private fun checkpoint():Unit = synchronized(lock) {
        if(cancelRequested || authorization?.isCurrent()==false) throw Cancelled()
    }
    private fun checkStageDigest(file: File, length: Long, target: ByteArray) =
        file.inputStream().use { matches(it,length,target,::checkpoint) }

    /** Compare bounded streams including EOF; provider readback, not the write-side bytes. */
    private fun matches(input:InputStream, length:Long, expected:ByteArray, tick:()->Unit):Boolean {
        val sha=MessageDigest.getInstance("SHA-256")
        val buffer=ByteArray(CHUNK_BYTES)
        var left=length
        while (left>0L) {
            tick()
            val read=input.read(buffer,0,minOf(left,buffer.size.toLong()).toInt())
            if (read<=0) return false
            sha.update(buffer,0,read)
            left-=read
        }
        tick()
        return input.read()==-1 && MessageDigest.isEqual(expected,sha.digest())
    }

    private fun digest(file:File,length:Long):ByteArray = file.inputStream().use { input ->
        val sha=MessageDigest.getInstance("SHA-256")
        val buffer=ByteArray(CHUNK_BYTES)
        var left=length
        while (left>0L) {
            checkpoint()
            val read=input.read(buffer,0,minOf(left,buffer.size.toLong()).toInt())
            check(read>0) { "Verified Studio stage ended early" }
            sha.update(buffer,0,read)
            left-=read
        }
        checkpoint()
        check(input.read()==-1) { "Studio stage grew during digest" }
        sha.digest()
    }

    private fun copyStage(file:File,pending:PendingDestination,length:Long,expected:ByteArray) {
        file.inputStream().use { input ->
            val sha=MessageDigest.getInstance("SHA-256")
            val buffer=ByteArray(CHUNK_BYTES)
            pending.openOutput().use { out ->
                var left=length
                while (left>0L) {
                    checkpoint()
                    val n=input.read(buffer,0,minOf(left,buffer.size.toLong()).toInt())
                    check(n>0) { "Studio stage ended during copy" }
                    sha.update(buffer,0,n)
                    out.write(buffer,0,n)
                    left-=n
                }
                checkpoint()
                check(input.read()==-1 && MessageDigest.isEqual(expected,sha.digest())) {
                    "Copied bytes did not match the verified Studio stage"
                }
            }
        }
    }

    private fun beginPublish() = synchronized(lock) {
        if(cancelRequested || authorization?.claimPublication()==false) throw Cancelled()
        state=state.publish()
    }

    fun run(privateStageDirectory: File,
            openEncoder: (File, VideoExportPlan, ()->Unit)->Encoder,
            inspect: (File, VideoExportPlan, ()->Unit)->Inspection,
            destination: ()->PendingDestination): Receipt {
        synchronized(lock) { check(!started) { "Motion export is single-use" }; started=true }
        var stageFile: File?=null
        var published=0L
        var cleanupFailed=false
        var failure: Throwable?=null
        var destinationCleanupFailed=false
        try {
            checkpoint()
            require(privateStageDirectory.isDirectory)
            val file=File.createTempFile("motion-",".mp4",privateStageDirectory)
            stageFile=file
            openEncoder(file,plan,::checkpoint).use { encoder ->
                checkpoint()
                state=state.start()
                for(i in 0 until plan.frameCount) {
                    checkpoint()
                    encoder.frame(i,plan.timestampUs(i),plan.rigAt(i))
                    state=state.submittedFrame(i)
                }
                checkpoint()
                encoder.finish()
            }
            checkpoint()
            state=state.encoded()
            val length=file.length()
            check(length>0 && file.isFile) { "Empty Studio stage" }
            val beforeVerification=digest(file,length)
            val inspection=inspect(file,plan,::checkpoint)
            check(inspection.bytes==length && checkStageDigest(file,length,beforeVerification)) {
                "Staged bytes changed during verification"
            }
            state=state.verified(inspection.frames)
            checkpoint()
            state=state.writePending()
            val pending=destination()
            try {
                checkpoint()
                copyStage(file,pending,length,beforeVerification)
                checkpoint()
                check(pending.openPendingReadback()?.use { matches(it,length,beforeVerification,::checkpoint) }==true) {
                    "Pending destination did not return the verified Studio bytes"
                }
                beginPublish()
            } catch(error:Throwable) {
                try { pending.abort() } catch(cleanup:Throwable) { error.addSuppressed(cleanup) }
                try { pending.close() } catch(cleanup:Throwable) { error.addSuppressed(cleanup) }
                throw error
            }

            // A provider can commit before its response is lost. Never delete or
            // silently retry after requesting visibility, even if it throws.
            try {
                try { pending.commit() } catch (_:Exception) { /* independently confirm below */ }
                val confirmed=try {
                    pending.openPublishedReadback()?.use { matches(it,length,beforeVerification) {} } == true
                } catch (_:Exception) { false }
                if (confirmed) {
                    published=length
                    state=state.published()
                } else {
                    state=state.publicationUnconfirmed()
                }
            } finally {
                try { pending.close() } catch (_:Exception) { destinationCleanupFailed=true }
            }
        } catch (cancelled: Cancelled) {
            // Do not disguise failed native teardown as clean user cancellation.
            if (cancelled.suppressed.isNotEmpty()) {
                state=state.fail()
                val error=IllegalStateException("Motion export cleanup failed during cancellation",cancelled)
                failure=error
                throw error
            }
            state=state.cancel()
        } catch (error: Throwable) {
            failure=error
            if(!state.terminal) state=state.fail()
            throw error
        } finally {
            stageFile?.let { file ->
                cleanupFailed = try { file.exists() && !file.delete() } catch (_:SecurityException) { true }
                if(cleanupFailed) failure?.addSuppressed(IllegalStateException("Private staging cleanup failed"))
            }
        }
        return Receipt(state,published,cleanupFailed,destinationCleanupFailed)
    }

    private companion object { const val CHUNK_BYTES=64*1024 }
}
