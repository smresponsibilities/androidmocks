package com.androidmocks.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DemandFrameBudgetTest {
    @Test fun stopsAfterFiniteAcceptedFrames() {
        val budget = DemandFrameBudget()
        assertFalse(budget.pending)
        budget.invalidate()
        repeat(3) {
            budget.record(true)
            assertTrue(budget.pending)
        }
        budget.record(true)
        assertFalse(budget.pending)
        assertThrows(IllegalStateException::class.java) { budget.record(true) }
    }

    @Test fun skipsNeverConsumeAcceptedFrameBudget() {
        val budget = DemandFrameBudget(2, 5)
        budget.invalidate()
        repeat(2) { budget.record(false) }
        budget.record(true)
        assertTrue(budget.pending)
        budget.record(false)
        budget.record(true)
        assertFalse(budget.pending)
    }

    @Test fun repeatedSkipsFailBoundedly() {
        val budget = DemandFrameBudget(2, 3)
        budget.invalidate()
        repeat(2) { budget.record(false) }
        assertThrows(IllegalStateException::class.java) { budget.record(false) }
    }

    @Test fun newChangeRestartsBudgetAndClearCancels() {
        val budget = DemandFrameBudget(2, 3)
        budget.invalidate()
        budget.record(false)
        budget.record(true)
        budget.invalidate()
        budget.record(true)
        assertTrue(budget.pending)
        budget.record(true)
        assertFalse(budget.pending)
        budget.invalidate()
        budget.clear()
        assertFalse(budget.pending)
    }
}
