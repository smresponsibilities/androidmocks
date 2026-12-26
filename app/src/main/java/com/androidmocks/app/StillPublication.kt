package com.androidmocks.app

import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream

/** A freshly created, user-authorized output. Never pass a pre-existing project or source here. */
internal class StillOutputTarget(val write: ()->OutputStream?,val read: ()->InputStream?,
    val publish: ()->Boolean,val discard: ()->Boolean)

internal object StillPublication {
    enum class Result { VERIFIED, WRITTEN_UNVERIFIED, FAILED, CLEANUP_UNCONFIRMED }
    private enum class Readback { MATCH, DIFFERENT, UNAVAILABLE }
    private const val CHUNK_BYTES=64*1024
    private const val MAX_BYTES=20*1024*1024 // 2048px still output; do not accept an arbitrary stream.

    fun validate(bytes: ByteArray) { require(bytes.size in 1..MAX_BYTES) }

    fun save(bytes: ByteArray,target: StillOutputTarget,allowUnchecked: Boolean): Result {
        return try {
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
                Readback.UNAVAILABLE -> if (allowUnchecked) Result.WRITTEN_UNVERIFIED else return failed(target)
            }
            checkInterrupted()
            if (target.publish()) receipt else failed(target)
        } catch (_: Exception) { failed(target) }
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
