package com.androidmocks.app

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class ExportStorageBudgetTest {
    @Test fun exactBoundaryAndOverflow() {
        val estimate = 50L * 1024L * 1024L
        val required = 200L * 1024L * 1024L
        assertEquals(required, ExportStorageBudget.requiredBytes(estimate))
        ExportStorageBudget.requireAvailable(required, estimate)
        assertThrows(IOException::class.java) {
            ExportStorageBudget.requireAvailable(required - 1, estimate)
        }
        assertThrows(IllegalArgumentException::class.java) { ExportStorageBudget.requiredBytes(-1) }
        assertThrows(ArithmeticException::class.java) { ExportStorageBudget.requiredBytes(Long.MAX_VALUE) }
    }
}
