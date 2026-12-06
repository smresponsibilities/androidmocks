package com.androidmocks.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class DemandFrameBudgetTest {
    @Test fun oneAcceptedFrameCompletesStaticChange() {
        val budget = DemandFrameBudget()
        assertFalse(budget.pending)
        budget.invalidate()
        budget.record(true, 0)
        assertFalse(budget.pending)
        assertTrue(budget.diagnostics(0).contains("accepted=1 skipped=0"))
        assertThrows(IllegalStateException::class.java) { budget.record(false, 1) }
    }

    @Test fun skipsNeverCompleteAChange() {
        val budget = DemandFrameBudget(5)
        budget.invalidate()
        repeat(4) {
            budget.record(false, it.toLong())
            assertTrue(budget.pending)
        }
        budget.record(true, 4)
        assertFalse(budget.pending)
        assertTrue(budget.diagnostics(4).contains("accepted=1 skipped=4"))
    }

    @Test fun repeatedSkipsFailBoundedly() {
        val budget = DemandFrameBudget(3)
        budget.invalidate()
        repeat(2) { budget.record(false, it.toLong()) }
        val error = assertThrows(IllegalStateException::class.java) { budget.record(false, 2) }
        assertTrue(error.message.orEmpty().contains("accepted=0 skipped=3"))
    }

    @Test fun elapsedDeadlineAlsoBoundsRetries() {
        val budget = DemandFrameBudget(120, 100)
        budget.invalidate()
        budget.record(false, 0)
        assertThrows(IllegalStateException::class.java) { budget.record(false, 100) }
    }

    @Test fun newChangeRestartsBudgetAndClearCancels() {
        val budget = DemandFrameBudget(3)
        budget.invalidate()
        budget.record(false, 0)
        budget.invalidate()
        assertEquals(2L, budget.generation)
        budget.record(true, 1)
        assertFalse(budget.pending)
        budget.invalidate()
        budget.clear()
        assertFalse(budget.pending)
        assertThrows(IllegalStateException::class.java) { budget.record(true, 2) }
    }

    @Test fun seededSkippedFrameSequencesStopAfterSubmission() {
        val random = Random(3406)
        val budget = DemandFrameBudget()
        repeat(10_000) {
            budget.invalidate()
            val skipped = random.nextInt(0, 120)
            repeat(skipped) { attempt ->
                budget.record(false, attempt * 16_000_000L)
                assertTrue(budget.pending)
            }
            budget.record(true, skipped * 16_000_000L)
            assertFalse(budget.pending)
            assertTrue(budget.diagnostics(skipped * 16_000_000L).contains("accepted=1 skipped=$skipped "))
            budget.invalidate()
            budget.clear()
            assertFalse(budget.pending)
        }
    }
}
