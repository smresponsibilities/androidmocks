package com.androidmocks.app

import java.io.IOException

/** Conservative preflight, not a reservation. Later writes can still fail with ENOSPC. */
internal object ExportStorageBudget {
    const val RESERVE_BYTES: Long = 100L * 1024L * 1024L

    fun requiredBytes(estimatedPayloadBytes: Long): Long {
        require(estimatedPayloadBytes >= 0)
        return Math.addExact(Math.multiplyExact(2L, estimatedPayloadBytes), RESERVE_BYTES)
    }

    fun requireAvailable(availableBytes: Long, estimatedPayloadBytes: Long) {
        if (availableBytes < requiredBytes(estimatedPayloadBytes)) {
            throw IOException("Insufficient app-volume storage for staging and publication")
        }
    }
}
