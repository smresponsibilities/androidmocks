package com.androidmocks.app

/** Owner-thread, replaceable native surface binding. Failed teardown poisons the lease. */
internal class SurfaceLease<T : Any>(
    private val destroy: (T) -> Unit,
    private val synchronize: () -> Unit,
) {
    private val owner = Thread.currentThread()
    private var value: T? = null
    private var fatal: NativeCleanupFailure? = null
    private var fatalError: Error? = null
    private var transitioning = false

    private fun checkHealthy() {
        check(Thread.currentThread() === owner)
        fatal?.let { throw it }
        fatalError?.let { throw it }
        check(!transitioning)
    }

    val current: T? get() { checkHealthy(); return value }
    val bound: Boolean get() = current != null

    fun attach(create: () -> T) {
        checkHealthy()
        check(value == null) { "Surface already bound" }
        transitioning = true
        try { value = create() } finally { transitioning = false }
    }

    fun detach() {
        checkHealthy()
        val old = value ?: return
        value = null
        transitioning = true
        var slot = NativeSessionLifetime.Slot.SWAP_CHAIN
        try {
            destroy(old)
            slot = NativeSessionLifetime.Slot.SYNCHRONIZE
            synchronize()
        } catch (failure: RuntimeException) {
            val poisoned = NativeCleanupFailure(slot, failure)
            fatal = poisoned
            throw poisoned
        } catch (failure: Error) {
            fatalError = failure
            throw failure
        } finally {
            transitioning = false
        }
    }
}
