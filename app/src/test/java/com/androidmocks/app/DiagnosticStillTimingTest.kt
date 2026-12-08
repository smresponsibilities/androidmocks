package com.androidmocks.app

import org.junit.Test

class DiagnosticStillTimingTest {
    @Test fun aggregatesOnlyCompletedCaptures() {
        val trace=DiagnosticStillTiming()
        trace.record(2_000_000,4_000_000,6_000_000,8_000_000)
        trace.record(4_000_000,8_000_000,12_000_000,16_000_000)
        val report=trace.report()
        check("timed_stills=2" in report)
        check("readback_mean_ms=3.0, readback_p95_ms=4.0" in report)
        check("encode_mean_ms=6.0, encode_p95_ms=8.0" in report)
        check("verify_mean_ms=9.0, verify_p95_ms=12.0" in report)
        check("publish_cleanup_mean_ms=12.0, publish_cleanup_p95_ms=16.0" in report)
    }
    @Test fun rejectsInvalidAndExcessSamples() {
        val trace=DiagnosticStillTiming()
        check(runCatching { trace.report() }.isFailure)
        check(runCatching { trace.record(0,0,-1,0) }.isFailure)
        repeat(12) { trace.record(0,0,0,0) }
        check("timed_stills=12" in trace.report())
        check(runCatching { trace.record(0,0,0,0) }.isFailure)
    }
}
