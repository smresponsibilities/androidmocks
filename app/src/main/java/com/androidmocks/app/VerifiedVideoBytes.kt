package com.androidmocks.app

import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest

/** Byte identity for an exclusively owned, closed private video staging file.
 * Copy only into an unpublished destination; caller must roll back any failure.
 * No claim of atomic writes to arbitrary document providers.
 */
internal data class VerifiedVideoBytes(val length: Long, val sha256: String) {
    init {
        require(length > 0 && sha256.matches(Regex("[0-9a-f]{64}")))
    }

    fun copyToPending(file: File, output: OutputStream, cancelled: () -> Boolean = { false }) {
        val copied = scan(file, output, length, cancelled)
        check(copied == this) { "Staged video bytes changed after verification" }
    }

    companion object {
        fun identify(file: File, cancelled: () -> Boolean = { false }): VerifiedVideoBytes {
            check(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) { "Invalid staged video file" }
            return scan(file, null, file.length(), cancelled)
        }

        private fun scan(file: File, output: OutputStream?, expectedLength: Long,
                         cancelled: () -> Boolean): VerifiedVideoBytes {
            require(expectedLength > 0)
            check(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) && file.length() == expectedLength) {
                "Staged video length or file type changed"
            }
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    if (cancelled() || Thread.currentThread().isInterrupted) throw InterruptedIOException("Video copy cancelled")
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (n == 0 || n.toLong() > expectedLength - total) throw IOException("Staged video size changed")
                    digest.update(buffer, 0, n)
                    output?.write(buffer, 0, n)
                    total += n
                }
            }
            if (cancelled() || Thread.currentThread().isInterrupted) throw InterruptedIOException("Video copy cancelled")
            check(total == expectedLength && file.length() == expectedLength) { "Staged video size changed" }
            return VerifiedVideoBytes(total, digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) })
        }
    }
}
