package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class VideoRateTest {
    @Test fun fractionalRateDoesNotAccumulateError() {
        val r=VideoRate(30000,1001)
        assertEquals(300L,r.frameCount(10_000_000))
        assertEquals(33_366L,r.frameTimeUs(1,10_000_000))
        assertEquals(66_733L,r.frameTimeUs(2,10_000_000))
        assertEquals(9_976_633L,r.frameTimeUs(299,10_000_000))
        assertEquals(0L,r.frameCount(0))
    }
    @Test fun boundedVectorsMatchIndependentBigIntegerArithmetic() {
        val random=java.util.Random(77)
        repeat(2000) {
            val d=1+random.nextInt(1001)
            val n=d+random.nextInt(119*d+1)
            val duration=1+random.nextInt(300_000_000).toLong()
            val rate=VideoRate(n,d)
            val scale=java.math.BigInteger.valueOf(1_000_000L*d)
            val product=java.math.BigInteger.valueOf(duration)*java.math.BigInteger.valueOf(n.toLong())
            val count=((product+scale-java.math.BigInteger.ONE)/scale).longValueExact()
            assertEquals(count,rate.frameCount(duration))
            val index=(random.nextDouble()*count).toLong().coerceAtMost(count-1)
            val pts=(java.math.BigInteger.valueOf(index)*scale/java.math.BigInteger.valueOf(n.toLong())).longValueExact()
            assertEquals(pts,rate.frameTimeUs(index,duration))
            assertTrue(pts<duration)
        }
    }
    @Test fun invalidInputsFailClosed() {
        assertThrows(IllegalArgumentException::class.java) { VideoRate(0) }
        assertThrows(IllegalArgumentException::class.java) { VideoRate(121) }
        assertThrows(IllegalArgumentException::class.java) { VideoRate(30,0) }
        assertThrows(IllegalArgumentException::class.java) { VideoRate(30).frameCount(Long.MAX_VALUE) }
        assertThrows(IllegalArgumentException::class.java) { VideoRate(30).frameTimeUs(0,0) }
        assertThrows(IllegalArgumentException::class.java) { VideoSampleOrder(1_000_000,VideoRate(30),Long.MAX_VALUE) }
    }
    @Test fun sampleOracleRejectsDuplicateMissingReorderedAndExtraSamples() {
        val r=VideoRate(30)
        val good=VideoSampleOrder(100_000,r,1)
        for(i in 0L..2L) good.accept(1+r.frameTimeUs(i,100_000))
        good.finish()
        assertThrows(IllegalStateException::class.java) { good.accept(100_001) }
        val bad=VideoSampleOrder(100_000,r)
        bad.accept(0)
        assertThrows(IllegalStateException::class.java) { bad.accept(0) }
        assertThrows(IllegalStateException::class.java) { bad.accept(66_666) }
        assertThrows(IllegalStateException::class.java) { bad.finish() }
        bad.accept(33_333)
        bad.accept(66_666)
        bad.finish()
    }
}
