package com.androidmocks.app

import java.io.InputStream
import java.security.MessageDigest

/** Identity of the attempted output bytes, not an image cache or proof of publication. */
internal class PublishedStillBytes private constructor(val size:Int, private val digest:ByteArray) {
    init { require(size in 1..StillPublication.MAX_BYTES && digest.size==32) }

    constructor(bytes:ByteArray):this(bytes.size, hash(bytes))

    fun checkpointDigest():String = digest.joinToString("") { "%02x".format(it.toInt() and 255) }

    companion object {
        private fun hash(bytes:ByteArray):ByteArray {
            StillPublication.validate(bytes)
            return MessageDigest.getInstance("SHA-256").digest(bytes)
        }
        fun restore(size:Int,hex:String):PublishedStillBytes {
            require(Regex("[0-9a-f]{64}").matches(hex))
            return PublishedStillBytes(size,ByteArray(32){ i -> hex.substring(i*2,i*2+2).toInt(16).toByte() })
        }
    }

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
