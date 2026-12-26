package com.androidmocks.app

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** The user can detach from an unresponsive read without waiting for provider IPC.
 * Once an authorized atomic media promotion starts, cancellation no longer claims rollback.
 */
internal class ProviderPhotoRead<T> : Future<T> {
    private enum class State { READING, CANCELLED, COMMITTING, FINISHED }
    private val state = AtomicReference(State.READING)
    private val completion = CompletableFuture<T>()

    override fun cancel(mayInterruptIfRunning: Boolean): Boolean {
        if (!state.compareAndSet(State.READING,State.CANCELLED)) return false
        // Do not synchronously call the provider or interrupt the shared storage lane.
        completion.cancel(false)
        return true
    }

    override fun isCancelled(): Boolean = state.get()==State.CANCELLED
    override fun isDone(): Boolean = completion.isDone
    override fun get(): T = completion.get()
    override fun get(timeout: Long, unit: TimeUnit): T = completion.get(timeout,unit)
    fun whenComplete(observer:(T?,Throwable?)->Unit) { completion.whenComplete(observer) }

    fun checkActive() { if (isCancelled) throw CancellationException("Photo read cancelled") }
    fun beginPromotion() {
        if (!state.compareAndSet(State.READING,State.COMMITTING)) throw CancellationException("Photo read cancelled")
    }
    fun complete(value:T) {
        check(state.compareAndSet(State.COMMITTING,State.FINISHED))
        completion.complete(value)
    }
    fun fail(failure:Throwable) {
        if (state.compareAndSet(State.READING,State.FINISHED) || state.compareAndSet(State.COMMITTING,State.FINISHED))
            completion.completeExceptionally(failure)
    }
}

/** Spool to an open, immediately unlinked private file, not memory or a named original.
 * The provider-facing worker owns the descriptor and hands only LOCAL reads to project I/O.
 */
internal fun <T> withProviderPhoto(cache:File, read:ProviderPhotoRead<*>, limit:Long,
    exactLength:Boolean, source:()->InputStream, finish:(InputStream)->T): T {
    require(limit in 1..PhotoImport.MAX_BYTES)
    read.checkActive()
    val file=File.createTempFile("studio-provider-photo-", ".tmp",cache)
    val handle=try { RandomAccessFile(file,"rw") } catch(failure:Exception) {
        file.delete()
        throw failure
    }
    var unlinked=false
    try {
        val spool=handle
        unlinked=file.delete()
        if (!unlinked) throw IOException("Could not anonymize private photo spool")
        read.checkActive()
        source().use { external ->
            val chunk=ByteArray(32*1024)
            var total=0L
            while (true) {
                read.checkActive()
                val n=external.read(chunk)
                read.checkActive()
                if (n<0) break
                if (n==0) throw IOException("Empty photo read")
                total+=n
                if (total>limit) {
                    if (exactLength) throw ProjectStorage.OriginalMediaMismatch()
                    throw IOException("Photo exceeds byte limit")
                }
                spool.write(chunk,0,n)
            }
            if (exactLength && total!=limit) throw ProjectStorage.OriginalMediaMismatch()
            if (total==0L) throw IOException("Empty photo")
        }
        read.checkActive()
        spool.seek(0L)
        return finish(object:InputStream() {
            override fun read():Int { read.checkActive(); return spool.read() }
            override fun read(buffer:ByteArray,offset:Int,length:Int):Int {
                read.checkActive()
                return spool.read(buffer,offset,length)
            }
        })
    } finally {
        // The descriptor is unlinked and disposable; never lose a completed result
        // (and its media lease) because closing this read-only spool reported late.
        runCatching { handle.close() }
        if (!unlinked) file.delete() // The provider never wrote to this empty file.
    }
}
