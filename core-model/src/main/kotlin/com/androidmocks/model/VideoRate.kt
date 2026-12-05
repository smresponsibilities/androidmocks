package com.androidmocks.model

/** Bounded rational timebase shared with the independent host oracle.
 * All products are checked; no accumulated floating-point frame duration.
 */
data class VideoRate(val numerator: Int,val denominator: Int=1) {
    init {
        require(numerator in 1..120_000 && denominator in 1..1_001)
        require(numerator.toLong()>=denominator && numerator.toLong()<=120L*denominator)
    }
    private val scale=1_000_000L*denominator
    fun frameCount(durationUs: Long): Long {
        require(durationUs in 0..MotionTimeline.MAX_DURATION_US)
        val n=Math.multiplyExact(durationUs,numerator.toLong())
        return Math.addExact(n,scale-1)/scale
    }
    fun frameTimeUs(index: Long,durationUs: Long): Long {
        require(index in 0 until frameCount(durationUs))
        return Math.multiplyExact(index,scale)/numerator
    }
}

/** Streaming fail-closed sample oracle. Codec-config and EOS-without-data are not samples. */
class VideoSampleOrder(private val durationUs: Long,private val rate: VideoRate,private val offsetUs: Long=0) {
    val expectedCount=rate.frameCount(durationUs)
    var count=0L
        private set
    init { require(expectedCount>0 && offsetUs in 0..Long.MAX_VALUE-durationUs) }
    fun accept(ptsUs: Long) {
        check(count<expectedCount) { "Unexpected extra sample" }
        val expected=Math.addExact(offsetUs,rate.frameTimeUs(count,durationUs))
        check(ptsUs==expected) { "Sample $count: expected $expected us, got $ptsUs us" }
        count++
    }
    fun finish() { check(count==expectedCount) { "Missing samples: $count/$expectedCount" } }
}
