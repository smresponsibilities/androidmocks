package com.androidmocks.app

import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream

/** A freshly created, user-authorized output. Never pass a pre-existing project or source here. */
internal class StillOutputTarget(val write: ()->OutputStream?,val read: ()->InputStream?,
    val publish: ()->Boolean,val discard: ()->Boolean)

internal object StillPublication {
    enum class Result { VERIFIED, WRITTEN_UNVERIFIED, FAILED, CLEANUP_UNCONFIRMED, GALLERY_PUBLISH_UNCONFIRMED }
    private enum class Readback { MATCH, DIFFERENT, UNAVAILABLE }
    private const val CHUNK_BYTES=64*1024
    private const val MAX_BYTES=20*1024*1024 // 2048px still output; do not accept an arbitrary stream.

    fun validate(bytes: ByteArray) { require(bytes.size in 1..MAX_BYTES) }

    fun saveDocument(bytes: ByteArray,target: StillOutputTarget): Result =
        save(bytes,target,confirmGalleryVisible=null)

    /** A MediaStore reply can fail after visibility changed. After invoking the
     * update, this transaction will never delete the row, even if confirmation
     * fails. Exact visible readback can resolve a lost acknowledgement safely.
     */
    fun saveGallery(bytes: ByteArray,target: StillOutputTarget,confirmVisible: ()->Boolean): Result =
        save(bytes,target,confirmGalleryVisible=confirmVisible)

    private fun save(bytes: ByteArray,target: StillOutputTarget,confirmGalleryVisible: (() -> Boolean)?): Result {
        val verified=try {
            validate(bytes)
            requireNotNull(target.write()).use { stream ->
                var offset=0
                while (offset<bytes.size) {
                    checkInterrupted()
                    val n=minOf(CHUNK_BYTES,bytes.size-offset)
                    stream.write(bytes,offset,n)
                    offset+=n
                }
            }
            checkInterrupted()
            val receipt=when (verify(bytes,target)) {
                Readback.MATCH -> Result.VERIFIED
                Readback.DIFFERENT -> return failed(target)
                Readback.UNAVAILABLE -> if (confirmGalleryVisible==null) Result.WRITTEN_UNVERIFIED else return failed(target)
            }
            checkInterrupted()
            receipt
        } catch (_: Exception) { return failed(target) }

        val acknowledged=try { target.publish() } catch (_: Exception) { false }
        if (acknowledged) return verified
        if (confirmGalleryVisible==null) return failed(target)
        // Never roll back after a Gallery publish was attempted. We no longer
        // know whether this URI refers to a pending resource or a visible image.
        val visible=if (Thread.currentThread().isInterrupted) false else
            try { confirmGalleryVisible() } catch (_: Exception) { false }
        if (visible && verify(bytes,target)==Readback.MATCH) {
            return Result.VERIFIED
        }
        return Result.GALLERY_PUBLISH_UNCONFIRMED
    }

    private fun failed(target: StillOutputTarget): Result =
        if (runCatching(target.discard).getOrDefault(false)) Result.FAILED else Result.CLEANUP_UNCONFIRMED

    private fun checkInterrupted() {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("Still publication interrupted")
    }

    /** Compare a bounded byte stream including EOF, without a second full image allocation. */
    private fun verify(bytes: ByteArray,target: StillOutputTarget): Readback {
        var result=Readback.UNAVAILABLE
        try { target.read()?.use { stream -> result=compare(bytes,stream) } }
        catch (_: Exception) {
            // A close error cannot turn a proven mismatch into an unchecked success.
            if (result!=Readback.DIFFERENT) result=Readback.UNAVAILABLE
        }
        return result
    }

    private fun compare(bytes: ByteArray,stream: InputStream): Readback {
        val scratch=ByteArray(minOf(CHUNK_BYTES,bytes.size))
        var offset=0
        while (offset<bytes.size) {
            checkInterrupted()
            val n=stream.read(scratch,0,minOf(scratch.size,bytes.size-offset))
            if (n<0) return Readback.DIFFERENT
            if (n==0) throw IOException("Readback made no progress")
            for (i in 0 until n) if (scratch[i]!=bytes[offset+i]) return Readback.DIFFERENT
            offset+=n
        }
        return if (stream.read()==-1) Readback.MATCH else Readback.DIFFERENT
    }
}
