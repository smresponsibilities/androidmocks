package com.androidmocks.app

import org.junit.Assert.*
import org.junit.Test

class SurfaceLeaseTest {
    @Test fun repeatedSurfaceBindingsRetireAndSynchronizeExactlyOnce() {
        val calls = mutableListOf<String>()
        val lease = SurfaceLease<Int>({ calls.add("destroy:$it") }, { calls.add("sync") })
        repeat(100) { i ->
            lease.attach { i }
            assertEquals(i, lease.current)
            assertThrows(IllegalStateException::class.java) { lease.attach { -1 } }
            lease.detach()
            lease.detach()
            assertNull(lease.current)
        }
        assertEquals((0 until 100).flatMap { listOf("destroy:$it", "sync") }, calls)
    }

    @Test fun cleanupFailuresPermanentlyPoisonBinding() {
        for (failSync in listOf(false, true)) {
            var destroys = 0
            var syncs = 0
            val lease = SurfaceLease<Int>({
                destroys++
                if (!failSync) error("destroy")
            }, { syncs++; if (failSync) error("sync") })
            lease.attach { 1 }
            val first = assertThrows(NativeCleanupFailure::class.java) { lease.detach() }
            assertSame(first, assertThrows(NativeCleanupFailure::class.java) { lease.detach() })
            assertSame(first, assertThrows(NativeCleanupFailure::class.java) { lease.attach { 2 } })
            assertSame(first, assertThrows(NativeCleanupFailure::class.java) { lease.current })
            assertEquals(1, destroys)
            assertEquals(if (failSync) 1 else 0, syncs)
        }
    }

    @Test fun ownerAndErrorGuardsPreventFurtherNativeCalls() {
        val fatal = UnsatisfiedLinkError("injected")
        var syncs = 0
        val lease = SurfaceLease<Int>({ throw fatal }, { syncs++ })
        lease.attach { 1 }
        val rejected = java.util.concurrent.atomic.AtomicReference<Throwable?>()
        val thread = Thread { try { lease.detach() } catch (e: Throwable) { rejected.set(e) } }
        thread.start()
        thread.join(2000)
        assertFalse(thread.isAlive)
        assertTrue(rejected.get() is IllegalStateException)
        assertSame(fatal, assertThrows(UnsatisfiedLinkError::class.java) { lease.detach() })
        assertSame(fatal, assertThrows(UnsatisfiedLinkError::class.java) { lease.attach { 2 } })
        assertEquals(0, syncs)
    }
}
