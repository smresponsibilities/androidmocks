package com.androidmocks.app

/** Native operations are owner-thread only. A failed destroy leaves ownership uncertain. */
internal class NativeSessionLifetime {
    enum class State { INITIALIZING, READY, TEARING_DOWN, CLOSED, FATAL_ERROR }

    // Dependency order, not reverse creation order: synchronize before freeing assets.
    enum class Slot {
        SWAP_CHAIN, SYNCHRONIZE, MODEL, COMPANION_MODEL, THIRD_MODEL, SCREEN_TEXTURE, COMPANION_SCREEN, THIRD_SCREEN, BACKDROP, RESOURCES, ASSET_LOADER, MATERIALS,
        SKYBOX, INDIRECT_LIGHT, REFLECTION_TEXTURE, VIEW, RENDERER, SCENE, LIGHT, CAMERA, ENGINE
    }

    private val owner = Thread.currentThread()
    private val cleanup = mutableMapOf<Slot, () -> Unit>()
    var state = State.INITIALIZING
        private set

    fun checkOwner() {
        check(Thread.currentThread() === owner) { "Native session accessed from non-owner thread" }
    }

    fun register(slot: Slot, destroy: () -> Unit) {
        checkOwner()
        check(state == State.INITIALIZING)
        check(slot !in cleanup) { "Duplicate ownership: $slot" }
        cleanup[slot] = destroy
    }

    fun <T> acquire(slot: Slot, create: () -> T, destroy: (T) -> Unit): T {
        checkOwner()
        check(state == State.INITIALIZING && slot !in cleanup)
        val value = create()
        register(slot) { destroy(value) }
        return value
    }

    fun ready() {
        checkOwner()
        check(state == State.INITIALIZING)
        state = State.READY
    }

    fun requireReady() {
        checkOwner()
        check(state == State.READY)
    }

    fun close() {
        checkOwner()
        if (state == State.CLOSED || state == State.FATAL_ERROR) return
        check(state == State.INITIALIZING || state == State.READY)
        state = State.TEARING_DOWN
        for (slot in Slot.entries) {
            // Retire the cleanup action before executing it: never destroy twice.
            val destroy = cleanup.remove(slot) ?: continue
            try {
                destroy()
            } catch (failure: RuntimeException) {
                state = State.FATAL_ERROR
                cleanup.clear()
                throw NativeCleanupFailure(slot, failure)
            } catch (failure: Error) {
                state = State.FATAL_ERROR
                cleanup.clear()
                throw failure
            }
        }
        state = State.CLOSED
    }
}

/** Must escape the Activity callback: continuing with unknown native state is unsafe. */
internal class NativeCleanupFailure(
    val slot: NativeSessionLifetime.Slot,
    cause: RuntimeException,
) : IllegalStateException("Native teardown failed at $slot", cause)
