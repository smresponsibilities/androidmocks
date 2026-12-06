package com.androidmocks.app

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class VideoCommitGateTest {
    @Test fun cancellationPreventsPublication() {
        val gate=VideoCommitGate()
        assertTrue(gate.cancel())
        assertTrue(gate.isCancelled())
        assertFalse(gate.beginPublication())
        assertFalse(gate.cancel())
    }
    @Test fun publicationPreventsLateCancellation() {
        val gate=VideoCommitGate()
        assertTrue(gate.beginPublication())
        assertFalse(gate.cancel())
        assertFalse(gate.isCancelled())
        assertFalse(gate.beginPublication())
        gate.finish()
        assertFalse(gate.cancel())
        assertFalse(gate.beginPublication())
    }
    @Test fun concurrentBoundaryHasExactlyOneWinner() {
        repeat(100) {
            val gate=VideoCommitGate()
            val start=CountDownLatch(1)
            val winners=AtomicInteger()
            val cancel=thread { start.await(); if(gate.cancel()) winners.incrementAndGet() }
            val publish=thread { start.await(); if(gate.beginPublication()) winners.incrementAndGet() }
            start.countDown()
            cancel.join()
            publish.join()
            assertEquals(1,winners.get())
        }
    }
}
