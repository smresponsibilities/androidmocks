package com.androidmocks.app

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.RandomAccessFile

/** Owns a bounded, already unlinked recording until the single decoder lane accepts it. */
internal class PreparedRecording private constructor(private var descriptor: RandomAccessFile?) : AutoCloseable {
    @Synchronized fun take(): RandomAccessFile =
        checkNotNull(descriptor) { "Recording descriptor already transferred" }.also { descriptor = null }

    @Synchronized override fun close() {
        val owned=descriptor
        descriptor=null
        owned?.close()
    }

    companion object {
        const val MAX_BYTES = 96L*1024*1024

        /** Only the provider-facing worker may invoke or read the external source. */
        fun stage(cache: File,current: ()->Boolean,source: ()->InputStream): PreparedRecording {
            fun requireCurrent() { if (!current()) throw InterruptedIOException("Recording import cancelled") }
            requireCurrent()
            val path=File.createTempFile("recording-frame-", ".tmp", cache)
            val handle=try { RandomAccessFile(path,"rw") } catch (failure: Exception) {
                path.delete()
                throw failure
            }
            var unlinked=false
            var staged=false
            try {
                unlinked=path.delete()
                if (!unlinked) throw IOException("Cannot isolate temporary recording")
                requireCurrent()
                source().use { input ->
                    val buffer=ByteArray(64*1024)
                    var size=0L
                    while (true) {
                        requireCurrent()
                        val n=input.read(buffer)
                        requireCurrent()
                        if (n<0) break
                        if (n==0) throw IOException("Empty recording read")
                        size+=n
                        if (size>MAX_BYTES) throw IOException("Recording exceeds size limit")
                        handle.write(buffer,0,n)
                    }
                }
                requireCurrent()
                val header=ByteArray(12)
                handle.seek(0)
                handle.readFully(header)
                if (String(header,4,4,Charsets.US_ASCII)!="ftyp") throw IOException("Expected an MP4 recording")
                handle.seek(0)
                requireCurrent()
                return PreparedRecording(handle).also { staged=true }
            } finally {
                if (!staged) runCatching { handle.close() }
                if (!unlinked) path.delete()
            }
        }
    }
}
