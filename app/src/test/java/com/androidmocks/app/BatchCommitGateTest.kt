package com.androidmocks.app

import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

class BatchCommitGateTest {
    private fun rejects(action: () -> Unit) {
        check(runCatching(action).exceptionOrNull() is IllegalStateException)
    }

    @Test fun exactlyTenCommits() {
        val gate = BatchCommitGate(10)
        repeat(10) { check(gate.beginPublication(it)); check(gate.completePublication(it) == it + 1) }
        check(!gate.cancel())
        check(gate.finish() == 10)
        rejects { gate.beginPublication(9) }
    }

    @Test fun cancellationAfterFourCommits() {
        val gate = BatchCommitGate(10)
        repeat(4) { check(gate.beginPublication(it)); check(gate.completePublication(it) == it + 1) }
        check(gate.cancel())
        check(!gate.beginPublication(4))
        check(gate.finish() == 4)
    }

    @Test fun inFlightCommitRetiresBeforeCancellation() {
        val gate = BatchCommitGate(10)
        check(gate.beginPublication(0))
        check(gate.cancel())
        check(gate.completePublication(0) == 1)
        check(!gate.beginPublication(1))
        check(gate.finish() == 1)
    }

    @Test fun failedPublicationCannotBeRetried() {
        val gate = BatchCommitGate(10)
        check(gate.beginPublication(0))
        gate.failPublication(0)
        rejects { gate.beginPublication(0) }
        check(gate.finish() == 0)
    }

    @Test fun rejectsOutOfOrderAndDuplicateCallbacks() {
        val gate = BatchCommitGate(2)
        rejects { gate.beginPublication(1) }
        check(gate.beginPublication(0))
        rejects { gate.beginPublication(0) }
        rejects { gate.finish() }
        rejects { gate.completePublication(1) }
        check(gate.completePublication(0) == 1)
        rejects { gate.completePublication(0) }
        check(gate.finish() == 1)
    }

    @Test fun concurrentCancellationAndPublicationHaveOneAdmissionBoundary() {
        repeat(100) {
            val gate = BatchCommitGate(2)
            val start = CountDownLatch(1)
            val publish = FutureTask { start.await(); gate.beginPublication(0) }
            val cancel = FutureTask { start.await(); gate.cancel() }
            Thread(publish).start()
            Thread(cancel).start()
            start.countDown()
            val admitted = publish.get(5, TimeUnit.SECONDS)
            check(cancel.get(5, TimeUnit.SECONDS))
            if (admitted) check(gate.completePublication(0) == 1)
            check(!gate.beginPublication(if (admitted) 1 else 0))
            check(gate.finish() == if (admitted) 1 else 0)
        }
    }
}
