package com.androidmocks.app

import java.io.InputStream
import java.security.MessageDigest

/** Identity of the attempted output bytes, not an image cache or proof of publication. */
internal class PublishedStillBytes(bytes:ByteArray) {
    private val size=bytes.size
    init { StillPublication.validate(bytes) }
    private val digest=MessageDigest.getInstance("SHA-256").digest(bytes)

    /** Decode from the same verified byte snapshot, never a separate provider read. */
    fun readExact(open:()->InputStream?):ByteArray? {
        val bytes=ByteArray(size)
        return try {
            open()?.use { stream ->
                var offset=0
                while (offset<bytes.size) {
                    if(Thread.currentThread().isInterrupted) return null
                    val found=stream.read(bytes,offset,minOf(64*1024,bytes.size-offset))
                    if(found<=0) return null
                    offset+=found
                }
                if(stream.read()!=-1) return null
                if(!MessageDigest.isEqual(digest,MessageDigest.getInstance("SHA-256").digest(bytes))) return null
                bytes
            }
        } catch (_:Exception) { null }
    }
}
