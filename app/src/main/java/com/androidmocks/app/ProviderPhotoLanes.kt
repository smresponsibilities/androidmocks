package com.androidmocks.app

import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Two admitted photo reads, regardless of what the provider or a result observer does.
 * A finite dispatch buffer bridges an already-completed read's observer tail; it
 * cannot admit another request while both real provider operations remain blocked.
 */
internal class ProviderPhotoLanes {
    private val slots=Semaphore(MAX_READS)
    private val workers=ThreadPoolExecutor(
        MAX_READS,MAX_READS,10L,TimeUnit.SECONDS,ArrayBlockingQueue(MAX_READS),
    ) { task -> Thread(task,"StudioPhotoProvider").apply { isDaemon=true } }.apply {
        allowCoreThreadTimeOut(true)
    }

    fun <T> submit(read:ProviderPhotoRead<T>,operation:()->T) {
        if(!slots.tryAcquire()) {
            read.fail(IOException(BUSY))
            return
        }
        val task=Runnable {
            val result=try {
                runCatching { read.checkActive(); operation() }
            } finally {
                // The provider descriptor/spool and storage operation are finished.
                // Release admission before publishing either result to its observers.
                slots.release()
            }
            result.fold(read::complete,read::fail)
        }
        try {
            workers.execute(task)
        } catch(failure:RejectedExecutionException) {
            slots.release()
            read.fail(IOException(BUSY,failure))
            return
        }
        read.whenComplete { _,_ ->
            // Exactly one owner releases the permit. A running task (even one
            // cancelled by its caller) retains it until the provider really exits.
            if(read.isCancelled && workers.remove(task)) slots.release()
        }
    }

    private companion object {
        const val MAX_READS=2
        const val BUSY="Other image providers are still reading"
    }
}
