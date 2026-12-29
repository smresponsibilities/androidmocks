package com.androidmocks.app

import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream

/** A fresh pending MediaStore row owned by this app. */
internal class StillOutputTarget(val write: ()->OutputStream?,val read: ()->InputStream?,
    val publish: ()->Boolean,val discard: ()->Boolean,val beforeVisibility:()->Unit={},
    val prepareCheckpoint:()->GalleryStillCheckpoint.Prepared?={null})

/** Files has no owned pending row. Never truncate or delete the URI returned by its picker. */
internal sealed interface StillDocumentOpen {
    data class Empty(val output:OutputStream):StillDocumentOpen
    data object Existing:StillDocumentOpen
    data object Unsupported:StillDocumentOpen
}

internal object StillPublication {
    enum class Result {
        VERIFIED, WRITTEN_UNVERIFIED, FAILED, CANCELLED, CLEANUP_UNCONFIRMED, GALLERY_PUBLISH_UNCONFIRMED,
        DOCUMENT_EXISTING, DOCUMENT_UNSUPPORTED, DOCUMENT_INCOMPLETE, DOCUMENT_WRITE_UNCONFIRMED,
    }
    private enum class Readback { MATCH, DIFFERENT, UNAVAILABLE }
    private const val CHUNK_BYTES=64*1024
    const val MAX_BYTES=20*1024*1024 // 2048px still output; do not accept an arbitrary stream.

    fun validate(bytes: ByteArray) { require(bytes.size in 1..MAX_BYTES) }

    fun saveDocument(bytes:ByteArray,open:()->StillDocumentOpen,read:()->InputStream?):Result {
        if(bytes.size !in 1..MAX_BYTES) return Result.FAILED
        val target=try {
            checkInterrupted()
            open()
        } catch (_:Exception) { StillDocumentOpen.Unsupported }
        val output=when(target) {
            StillDocumentOpen.Existing -> return Result.DOCUMENT_EXISTING
            StillDocumentOpen.Unsupported -> return Result.DOCUMENT_UNSUPPORTED
            is StillDocumentOpen.Empty -> target.output
        }
        // Returning an error (notably on close) doesn't prove the provider
        // discarded any bytes. Resolve using the exact document, never retry or delete it.
        val writerClosed=try { copy(bytes,output); true } catch (_:Exception) { false }
        return when(verify(bytes,read)) {
            Readback.MATCH -> Result.VERIFIED
            Readback.DIFFERENT -> Result.DOCUMENT_INCOMPLETE
            Readback.UNAVAILABLE ->
                if(writerClosed) Result.WRITTEN_UNVERIFIED else Result.DOCUMENT_WRITE_UNCONFIRMED
        }
    }

    /** A MediaStore reply can fail after visibility changed. After invoking the
     * update, this transaction will never delete the row, even if confirmation
     * fails. Require exact visible readback for both acknowledged and lost replies.
     */
    fun saveGallery(bytes:ByteArray,target:StillOutputTarget,attempt:PendingGalleryWrite=PendingGalleryWrite(),
        confirmVisible:()->Boolean):Result {
        val verified=try {
            validate(bytes)
            checkInterrupted()
            attempt.checkPending()
            copy(bytes,requireNotNull(target.write()),attempt::checkPending)
            checkInterrupted()
            val matched=verify(bytes,target.read,attempt::checkPending)==Readback.MATCH
            checkInterrupted()
            matched
        } catch (_:Exception) { false }
        if(!verified) return rollback(target,attempt)

        // Fsync the exact new recovery hint without replacing an earlier receipt
        // while this still can be cancelled. Only a winning claim may install it.
        val checkpoint=try {
            attempt.checkPending()
            target.beforeVisibility()
            attempt.checkPending()
            target.prepareCheckpoint()
        } catch (_:Exception) {
            return rollback(target,attempt)
        }
        try {
            if(Thread.currentThread().isInterrupted || !attempt.claimPublication()) return rollback(target,attempt)
            try { checkpoint?.install() } catch (_:Exception) { return rollback(target,attempt) }
            attempt.markVisibilityRequested()
            try { target.publish() } catch (_:Exception) { /* Verify the exact row below. */ }
            // An acknowledged update is not evidence of the visible bytes. Equally,
            // a lost reply does not mean the update failed. Always prove both.
            val visible=if (Thread.currentThread().isInterrupted) false else
                try { confirmVisible() } catch (_:Exception) { false }
            return if (visible && verify(bytes,target.read)==Readback.MATCH) Result.VERIFIED
                else Result.GALLERY_PUBLISH_UNCONFIRMED
        } finally {
            runCatching { checkpoint?.close() }
        }
    }

    private fun copy(bytes:ByteArray,output:OutputStream,boundary:()->Unit={}) = output.use { stream ->
        var offset=0
        while (offset<bytes.size) {
            checkInterrupted()
            boundary()
            val n=minOf(CHUNK_BYTES,bytes.size-offset)
            stream.write(bytes,offset,n)
            offset+=n
        }
    }

    private fun rollback(target:StillOutputTarget,attempt:PendingGalleryWrite):Result {
        val cancelled=attempt.sealUnpublished()
        return if (!runCatching(target.discard).getOrDefault(false)) Result.CLEANUP_UNCONFIRMED
            else if (cancelled) Result.CANCELLED else Result.FAILED
    }

    private fun checkInterrupted() {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("Still publication interrupted")
    }

    /** Compare a bounded byte stream including EOF, without a second full image allocation. */
    private fun verify(bytes:ByteArray,read:()->InputStream?,boundary:()->Unit={}):Readback {
        var result=Readback.UNAVAILABLE
        try {
            checkInterrupted()
            boundary()
            read()?.use { stream -> result=compare(bytes,stream,boundary) }
        }
        catch (_: Exception) {
            // A close error cannot turn a proven mismatch into an unchecked success.
            if (result!=Readback.DIFFERENT) result=Readback.UNAVAILABLE
        }
        return result
    }

    private fun compare(bytes:ByteArray,stream:InputStream,boundary:()->Unit):Readback {
        val scratch=ByteArray(minOf(CHUNK_BYTES,bytes.size))
        var offset=0
        while (offset<bytes.size) {
            checkInterrupted()
            boundary()
            val n=stream.read(scratch,0,minOf(scratch.size,bytes.size-offset))
            if (n<0) return Readback.DIFFERENT
            if (n==0) throw IOException("Readback made no progress")
            for (i in 0 until n) if (scratch[i]!=bytes[offset+i]) return Readback.DIFFERENT
            offset+=n
        }
        return if (stream.read()==-1) Readback.MATCH else Readback.DIFFERENT
    }
}
