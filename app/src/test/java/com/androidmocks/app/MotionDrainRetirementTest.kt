package com.androidmocks.app

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

class MotionDrainRetirementTest {
    @Test fun timeoutRetainsOwnershipAndEventuallyReleasesExactlyOnceAfterDrain() {
        val slot=MotionEncoderSlot()
        val retirement=MotionDrainRetirement(slot)
        val entered=CountDownLatch(1)
        val unblock=CountDownLatch(1)
        val releaseCount=AtomicInteger()
        val phase=AtomicInteger()
        val media=retirement.drain {
            entered.countDown()
            check(unblock.await(10,TimeUnit.SECONDS))
            check(phase.compareAndSet(0,1))
            30
        }
        try {
            assertTrue(entered.await(5,TimeUnit.SECONDS))
            retirement.retire {
                check(phase.compareAndSet(1,2))
                releaseCount.incrementAndGet()
            }
            val timeout=assertThrows(MotionDrainRetirement.Pending::class.java) { retirement.awaitRetired(30L) }
            assertTrue(timeout.cause is TimeoutException)
            assertEquals(0,releaseCount.get())
            assertFalse(media.isDone)
            assertThrows(IllegalStateException::class.java) { MotionDrainRetirement(slot) }
            assertThrows(IllegalStateException::class.java) { retirement.retire { error("duplicate release") } }
        } finally { unblock.countDown() }
        retirement.awaitRetired(5_000L)
        assertEquals(30,media.get().toInt())
        assertEquals(1,releaseCount.get())
        val retry=MotionDrainRetirement(slot)
        retry.retire { check(phase.compareAndSet(2,3)) }
        retry.awaitRetired(5_000L)
        assertEquals(3,phase.get())
    }

    @Test fun interruptedOwnerDoesNotCancelTheAlreadyQueuedNativeRelease() {
        val slot=MotionEncoderSlot()
        val running=MotionDrainRetirement(slot)
        val unblock=CountDownLatch(1)
        val freed=AtomicInteger()
        val pending=running.drain { check(unblock.await(10,TimeUnit.SECONDS)) }
        running.retire { freed.incrementAndGet() }
        try {
            Thread.currentThread().interrupt()
            val error=assertThrows(MotionDrainRetirement.Pending::class.java) { running.awaitRetired(5_000L) }
            assertTrue(error.cause is InterruptedException)
            assertTrue(Thread.currentThread().isInterrupted)
            assertFalse(pending.isCancelled)
            assertThrows(IllegalStateException::class.java) { MotionDrainRetirement(slot) }
        } finally {
            Thread.interrupted()
            unblock.countDown()
        }
        running.awaitRetired(5_000L)
        assertEquals(1,freed.get())
    }

    @Test fun failedNativeReleaseKeepsTheProcessSlotQuarantined() {
        val slot=MotionEncoderSlot()
        val running=MotionDrainRetirement(slot)
        val nativeReleaseFailure=IOException("release unconfirmed")
        running.retire { throw nativeReleaseFailure }
        val error=assertThrows(IllegalStateException::class.java) { running.awaitRetired(5_000L) }
        assertSame(nativeReleaseFailure,error.cause?.cause)
        assertThrows(IllegalStateException::class.java) { MotionDrainRetirement(slot) }
    }
}
