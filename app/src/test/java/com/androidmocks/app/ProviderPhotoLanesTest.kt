package com.androidmocks.app

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ProviderPhotoLanesTest {
    @Test fun retryBridgesACompletedReadObserverWhileAnotherProviderIsBlocked() {
        for(firstFails in listOf(false,true)) {
            val lanes=ProviderPhotoLanes()
            val allowProviderExit=CountDownLatch(1)
            val allowResultReturn=CountDownLatch(1)
            val observerEntered=CountDownLatch(1)
            val blockedEntered=CountDownLatch(1)
            val settled=ProviderPhotoRead<Int>()
            settled.whenComplete { _,_ -> observerEntered.countDown(); allowResultReturn.waitBounded() }
            try {
                lanes.submit(settled) {
                    if(firstFails) throw IOException("bad picked input")
                    settled.beginPromotion()
                    1
                }
                observerEntered.waitBounded()
                val blocked=ProviderPhotoRead<Int>()
                lanes.submit(blocked) {
                    blockedEntered.countDown()
                    allowProviderExit.waitBounded()
                    blocked.checkActive()
                    error("Cancelled provider cannot promote its late result")
                }
                blockedEntered.waitBounded()
                assertTrue(blocked.cancel(false))
                val retry=ProviderPhotoRead<Int>()
                lanes.submit(retry) { retry.beginPromotion(); 2 }
                assertFalse("Retry must be admitted during result delivery",retry.isDone)
                allowResultReturn.countDown()
                assertEquals(2,retry.get(5,TimeUnit.SECONDS).toInt())
                assertEquals("Retry must not wait on the old cancelled provider",1L,allowProviderExit.count)
            } finally {
                allowResultReturn.countDown()
                allowProviderExit.countDown()
            }
        }
    }

    @Test fun twoRealProvidersStillRejectAThirdEvenWhenOneCallerCancelled() {
        val lanes=ProviderPhotoLanes()
        val entered=CountDownLatch(2)
        val allowExit=CountDownLatch(1)
        val providers=listOf(ProviderPhotoRead<Int>(),ProviderPhotoRead<Int>())
        try {
            providers.forEach { read ->
                lanes.submit(read) { entered.countDown(); allowExit.waitBounded(); read.beginPromotion(); 1 }
            }
            entered.waitBounded()
            assertTrue(providers.first().cancel(false))
            val third=ProviderPhotoRead<Int>()
            lanes.submit(third) { error("A third external provider cannot run") }
            val rejected=assertThrows(ExecutionException::class.java) { third.get(1,TimeUnit.SECONDS) }
            assertEquals("Other image providers are still reading",rejected.cause?.message)
        } finally { allowExit.countDown() }
    }

    @Test fun cancellingQueuedHandoffFreesItsPermitWithoutInvokingTheProvider() {
        val lanes=ProviderPhotoLanes()
        val tailsEntered=CountDownLatch(2)
        val allowTailsExit=CountDownLatch(1)
        val invoked=AtomicInteger()
        try {
            repeat(2) {
                val settled=ProviderPhotoRead<Int>()
                settled.whenComplete { _,_ -> tailsEntered.countDown(); allowTailsExit.waitBounded() }
                lanes.submit(settled) { settled.beginPromotion(); 0 }
            }
            tailsEntered.waitBounded()
            val cancelled=ProviderPhotoRead<Int>()
            val kept=ProviderPhotoRead<Int>()
            lanes.submit(cancelled) { invoked.incrementAndGet(); cancelled.beginPromotion(); 1 }
            lanes.submit(kept) { invoked.incrementAndGet(); kept.beginPromotion(); 2 }
            assertFalse(cancelled.isDone)
            assertFalse(kept.isDone)
            assertTrue(cancelled.cancel(false))
            val replacement=ProviderPhotoRead<Int>()
            lanes.submit(replacement) { invoked.incrementAndGet(); replacement.beginPromotion(); 3 }
            assertFalse("Cancelled queued task must release only its own slot",replacement.isDone)
            allowTailsExit.countDown()
            assertEquals(2,kept.get(5,TimeUnit.SECONDS).toInt())
            assertEquals(3,replacement.get(5,TimeUnit.SECONDS).toInt())
            assertEquals(2,invoked.get())
        } finally { allowTailsExit.countDown() }
    }

    private fun CountDownLatch.waitBounded() { check(await(5,TimeUnit.SECONDS)) }
}
