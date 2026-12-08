package com.androidmocks.app

import java.nio.ByteBuffer

/** Owner-thread two-slot staging ring. A slot is not reusable until the
 * native PixelBufferDescriptor completion callback returns its exact lease.
 * If both slots are busy, live preview can drop a frame. Never use this
 * policy for export frames or still capture.
 */
internal class PreviewUploadRing {
    private class Slot(var buffer: ByteBuffer? = null, var lease: Lease? = null)
    internal class Lease internal constructor(val bytes: ByteBuffer)
    private val slots = List(2) { Slot() }
    var allocationCount = 0L
        private set
    var completionCount = 0L
        private set
    val pendingCount: Int get() = slots.count { it.lease != null }

    fun acquire(source: ByteBuffer): Lease? {
        val slot = slots.firstOrNull { it.lease == null } ?: return null
        val count = source.remaining()
        require(count > 0)
        val buffer = slot.buffer?.takeIf { it.capacity() == count }
            ?: ByteBuffer.allocateDirect(count).also { slot.buffer = it; allocationCount++ }
        buffer.clear()
        buffer.put(source.duplicate())
        buffer.flip()
        return Lease(buffer).also { slot.lease = it }
    }

    fun release(lease: Lease) {
        val slot = checkNotNull(slots.firstOrNull { it.lease === lease }) {
            "Unexpected or duplicate preview upload completion"
        }
        slot.lease = null
        completionCount++
    }
}
