package com.androidmocks.app

import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/** One native video job in this process, including its unfinished teardown. */
internal class MotionEncoderSlot {
    private val occupied=AtomicBoolean()
    fun acquire() {
        check(occupied.compareAndSet(false,true)) { "Previous motion encoder has not retired" }
    }
    fun retired() { check(occupied.compareAndSet(true,false)) }
}

/** App-side ownership of drain and release; never run a close concurrently with the native drain. */
internal class MotionDrainRetirement(private val slot:MotionEncoderSlot) {
    class Pending(cause:Exception):IllegalStateException("Motion encoder cleanup is still pending",cause)

    private val owner=Thread.currentThread()
    private val worker=Executors.newSingleThreadExecutor { task ->
        Thread(task,"studio-motion-drain").apply { isDaemon=true }
    }
    private var started=false
    private var retirement:Future<Unit>?=null
    init { slot.acquire() }

    fun <T> drain(task:()->T):Future<T> {
        checkOwner()
        check(!started && retirement==null)
        started=true
        return worker.submit(Callable(task))
    }

    fun retire(release:()->Unit) {
        checkOwner()
        check(retirement==null)
        // Schedule release before taking any wait which can time out or be interrupted.
        retirement=worker.submit(Callable {
            release()
            slot.retired()
        })
        worker.shutdown()
    }

    fun awaitRetired(timeoutMillis:Long) {
        checkOwner()
        require(timeoutMillis>0)
        try {
            checkNotNull(retirement).get(timeoutMillis,TimeUnit.MILLISECONDS)
        } catch (timeout:TimeoutException) {
            // Do not cancel the queued release or reschedule against the live codec.
            throw Pending(timeout)
        } catch (interrupted:InterruptedException) {
            Thread.currentThread().interrupt()
            throw Pending(interrupted)
        } catch (failure:ExecutionException) {
            // If native release failed, keep the slot unavailable for this process.
            throw IllegalStateException("Motion encoder retirement failed",failure)
        }
    }

    private fun checkOwner() = check(Thread.currentThread()===owner)
}
