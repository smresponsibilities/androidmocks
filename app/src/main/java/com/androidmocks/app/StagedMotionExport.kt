package com.androidmocks.app

import com.androidmocks.model.CameraRig
import com.androidmocks.model.VideoExportPlan
import com.androidmocks.model.VideoJobState
import java.io.Closeable
import java.io.File
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.MessageDigest

/**
 * One job; run() must execute on the renderer/encoder owner thread, never the Android UI thread.
 * No live viewport or picker URI escapes into this class. An adapter must hold its own source-media
 * lease for run's lifetime. Private staging is created per run, and a destination is not allocated
 * until the closed MP4 has passed its independent verifier. No wall-clock scheduling is used.
 */
internal class StagedMotionExport(private val plan: VideoExportPlan) {
    interface Encoder : Closeable {
        /** Return only once this image was actually accepted, otherwise throw. */
        fun frame(index: Long, ptsUs: Long, rig: CameraRig)
        /** Submit EOS and finish muxing. close() must retire all native work on failure, too. */
        fun finish()
    }
    interface PendingDestination : Closeable {
        /** The sink must remain private/pending until commit; close without commit must abort. */
        fun openOutput(): OutputStream
        fun commit()
    }
    data class Inspection(val frames: Long, val bytes: Long)
    data class Receipt(val state: VideoJobState, val bytesPublished: Long, val scratchCleanupFailed: Boolean, val destinationCleanupFailed: Boolean)

    private val lock = Any()
    private var started = false
    private var cancelRequested = false
    @Volatile var state = VideoJobState.create(plan.frameCount)
        private set

    fun requestCancel(): Boolean = synchronized(lock) {
        if (!state.canCancel || cancelRequested) false
        else { cancelRequested=true; true }
    }

    private class Cancelled : Exception()
    private fun checkpoint() { synchronized(lock) { if(cancelRequested) throw Cancelled() } }
    private fun digest(file: File): ByteArray {
        val sha=MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer=ByteArray(64*1024)
            while (true) {
                checkpoint()
                val size=input.read(buffer)
                if (size<0) break
                sha.update(buffer,0,size)
            }
        }
        checkpoint()
        return sha.digest()
    }

    private fun beginPublish() = synchronized(lock) {
        if(cancelRequested) throw Cancelled()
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
            val beforeVerification=digest(file)
            val inspection=inspect(file,plan,::checkpoint)
            check(file.isFile && inspection.bytes>0 && file.length()==inspection.bytes) { "Invalid staged length" }
            check(MessageDigest.isEqual(beforeVerification,digest(file))) { "Staged bytes changed during verification" }
            state=state.verified(inspection.frames)
            beginPublish()
            val pending=destination()
            try {
                val publishedDigest=MessageDigest.getInstance("SHA-256")
                val copied=DigestInputStream(file.inputStream(),publishedDigest).use { input ->
                    pending.openOutput().use { out -> input.copyTo(out) }
                }
                check(copied==inspection.bytes && MessageDigest.isEqual(beforeVerification,publishedDigest.digest())) {
                    "Published bytes did not match the verified Studio stage"
                }
                pending.commit()
                // From this point the external transaction is committed, even if its handle fails to close.
                published=copied
                state=state.published()
            } catch(error:Throwable) {
                try { pending.close() } catch(closeError:Throwable) { error.addSuppressed(closeError) }
                throw error
            }
            // Close failure after commit is a cleanup problem, not a second opportunity to publish.
            try { pending.close() } catch (_:Exception) { destinationCleanupFailed=true }
        } catch (cancelled: Cancelled) {
            // Do not disguise failed native teardown as clean user cancellation.
            if (cancelled.suppressed.isNotEmpty()) {
                state=state.fail()
                val error=IllegalStateException("Encoder teardown failed during cancellation",cancelled)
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
}
