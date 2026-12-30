package com.androidmocks.app

import org.junit.Assert.*
import org.junit.Test
import com.androidmocks.app.NativeSessionLifetime.Slot
import com.androidmocks.app.NativeSessionLifetime.State

class NativeSessionLifetimeTest {
    private val creation = listOf(
        Slot.ENGINE, Slot.SYNCHRONIZE, Slot.RENDERER, Slot.SCENE, Slot.VIEW,
        Slot.CAMERA, Slot.SKYBOX, Slot.LIGHT, Slot.REFLECTION_TEXTURE, Slot.INDIRECT_LIGHT,
        Slot.MATERIALS, Slot.ASSET_LOADER,
        Slot.RESOURCES, Slot.MODEL, Slot.COMPANION_MODEL, Slot.THIRD_MODEL,
        Slot.SCREEN_TEXTURE, Slot.COMPANION_SCREEN, Slot.THIRD_SCREEN,
        Slot.BACKDROP, Slot.SWAP_CHAIN,
    )

    @Test fun everyPartialAllocationPrefixUsesDependencyOrder() {
        for (count in 1..creation.size) {
            val life = NativeSessionLifetime()
            val destroyed = mutableListOf<Slot>()
            val acquired = creation.take(count)
            acquired.forEach { slot -> life.acquire<Slot>(slot, { slot }) { destroyed.add(it) } }
            if (count < creation.size) {
                try {
                    life.acquire<Slot>(creation[count], { throw IllegalArgumentException("factory failed") }) {
                        fail("Unallocated resource must not be destroyed")
                    }
                    fail("Expected initialization failure")
                } catch (_: IllegalArgumentException) { }
            } else life.ready()
            life.close()
            life.close()
            assertEquals(Slot.entries.filter { it in acquired }, destroyed)
            assertEquals(State.CLOSED, life.state)
        }
    }

    @Test fun everyCleanupFailureStopsLaterNativeCalls() {
        assertEquals(Slot.entries.toSet(),creation.toSet())
        assertTrue(Slot.SYNCHRONIZE.ordinal<Slot.COMPANION_MODEL.ordinal)
        assertTrue(Slot.COMPANION_MODEL.ordinal<Slot.COMPANION_SCREEN.ordinal)
        assertTrue(Slot.COMPANION_SCREEN.ordinal<Slot.MATERIALS.ordinal)
        assertTrue(Slot.SYNCHRONIZE.ordinal<Slot.THIRD_MODEL.ordinal)
        assertTrue(Slot.THIRD_MODEL.ordinal<Slot.THIRD_SCREEN.ordinal)
        assertTrue(Slot.THIRD_SCREEN.ordinal<Slot.MATERIALS.ordinal)
        for (bad in Slot.entries) {
            val life = NativeSessionLifetime()
            val called = mutableListOf<Slot>()
            creation.forEach { slot ->
                life.register(slot) {
                    called.add(slot)
                    if (slot == bad) throw IllegalStateException("injected")
                }
            }
            life.ready()
            try {
                life.close()
                fail("Expected fatal cleanup failure")
            } catch (failure: NativeCleanupFailure) {
                assertEquals(bad, failure.slot)
                assertEquals("injected", failure.cause?.message)
            }
            life.close()
            assertEquals(Slot.entries.take(bad.ordinal + 1), called)
            assertEquals(State.FATAL_ERROR, life.state)
        }
    }

    @Test fun errorsAreNotSwallowedAndNeverContinueCleanup() {
        val life = NativeSessionLifetime()
        var engineDestroyed = false
        val error = UnsatisfiedLinkError("injected JNI error")
        life.register(Slot.SYNCHRONIZE) { throw error }
        life.register(Slot.ENGINE) { engineDestroyed = true }
        try {
            life.close()
            fail("Expected JNI error")
        } catch (caught: UnsatisfiedLinkError) {
            assertSame(error, caught)
        }
        life.close()
        assertFalse(engineDestroyed)
        assertEquals(State.FATAL_ERROR, life.state)
    }

    @Test fun ownerThreadIsEnforcedBeforeNativeCall() {
        val life = NativeSessionLifetime()
        var destroyed = false
        life.register(Slot.ENGINE) { destroyed = true }
        life.ready()
        val result = java.util.concurrent.atomic.AtomicReference<Throwable?>()
        val other = Thread {
            try { life.close() } catch (failure: IllegalStateException) { result.set(failure) }
        }
        other.start()
        other.join(2000)
        assertFalse(other.isAlive)
        assertTrue(result.get() is IllegalStateException)
        assertFalse(destroyed)
        life.close()
        assertTrue(destroyed)
    }

    @Test fun duplicateRegistrationAndUseAfterCloseRejected() {
        val life = NativeSessionLifetime()
        life.register(Slot.ENGINE) {}
        assertThrows(IllegalStateException::class.java) { life.register(Slot.ENGINE) {} }
        life.ready()
        life.requireReady()
        life.close()
        assertThrows(IllegalStateException::class.java) { life.requireReady() }
        assertThrows(IllegalStateException::class.java) { life.register(Slot.VIEW) {} }
    }
}
