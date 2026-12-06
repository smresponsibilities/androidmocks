package com.androidmocks.app

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** Owned unpublished destination. Commit must report failure unless publication succeeds.
 * A rollback failure is surfaced, not converted into success.
 */
internal interface PendingVideoDestination<T> {
    fun openWrite(): OutputStream
    fun openRead(): InputStream
    fun commit(): T
    fun rollback()
}

/** Synchronous worker-only transaction. Cancellation is observed until the final
 * commit boundary; a request arriving during commit cannot undo successful publication.
 * The caller retains exclusive ownership of the source and serializes job transitions.
 */
internal object PendingVideoPublication {
    fun <T> publish(file: File, identity: VerifiedVideoBytes,
                    cancelled: () -> Boolean = { false },
                    create: () -> PendingVideoDestination<T>): T {
        checkActive(cancelled)
        val destination = create()
        try {
            destination.openWrite().use { identity.copyToPending(file, it, cancelled) }
            destination.openRead().use { verify(it, identity, cancelled) }
            checkActive(cancelled)
            return destination.commit()
        } catch (failure: Throwable) {
            // This is provider/file cleanup, not native renderer teardown.
            // Preserve the original failure and any rollback failure.
            try { destination.rollback() }
            catch (cleanup: Throwable) { if (cleanup !== failure) failure.addSuppressed(cleanup) }
            throw failure
        }
    }

    private fun checkActive(cancelled: () -> Boolean) {
        if (cancelled() || Thread.currentThread().isInterrupted) throw IOException("Video publication cancelled")
    }

    private fun verify(input: InputStream, identity: VerifiedVideoBytes, cancelled: () -> Boolean) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            checkActive(cancelled)
            val count = input.read(buffer)
            if (count < 0) break
            if (count == 0 || count.toLong() > identity.length - total) throw IOException("Pending destination size mismatch")
            digest.update(buffer, 0, count)
            total += count
        }
        checkActive(cancelled)
        val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        check(total == identity.length && hash == identity.sha256) { "Pending destination byte mismatch" }
    }
}
