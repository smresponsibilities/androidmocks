package com.androidmocks.app

import java.nio.ByteBuffer
import java.security.MessageDigest

/** Private immutable copy of the already fitted SDR RGBA texture.
 * The source owner must not mutate the source while freeze runs. No Bitmap,
 * Activity, content URI or editor-owned native resource is retained.
 */
internal class FrozenVideoScreen private constructor(
    val width: Int,
    val height: Int,
    private val bytes: ByteArray,
    val sha256: String,
) {
    /** Fresh direct storage for the export-owned texture upload. */
    fun uploadBuffer(): ByteBuffer = ByteBuffer.allocateDirect(bytes.size).apply {
        put(bytes)
        flip()
    }

    companion object {
        fun freeze(width: Int, height: Int, source: ByteBuffer): FrozenVideoScreen {
            require(width in 1..2048 && height in 1..2048)
            val count = Math.multiplyExact(Math.multiplyExact(width, height), 4)
            require(source.remaining() == count)
            val bytes = ByteArray(count)
            source.duplicate().get(bytes)
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            return FrozenVideoScreen(width, height, bytes, hash)
        }
    }
}
