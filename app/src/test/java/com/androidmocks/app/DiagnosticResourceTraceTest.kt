package com.androidmocks.app

import org.junit.Test

class DiagnosticResourceTraceTest {
    @Test fun peakAndClassDeltasIncludePostCleanupSample() {
        val trace=DiagnosticResourceTrace()
        val initial=mutableMapOf("file" to 4,"device" to 2)
        trace.record(DiagnosticResourceSample(0,100,1000,initial,0))
        initial["file"]=99
        trace.record(DiagnosticResourceSample(100,250,2200,mapOf("file" to 6,"device" to 5),2))
        trace.record(DiagnosticResourceSample(200,120,1100,mapOf("device" to 3,"pipe" to 1),1))
        val report=trace.report()
        check("resource_samples=3" in report)
        check("sampled_peak_pss_KiB=250" in report)
        check("sampled_peak_native_heap_bytes=2200" in report)
        check("fd_before=6, fd_after=4" in report)
        check("fd_class_delta=device=1,file=-4,pipe=1" in report)
        check("thermal_sampled_max=2" in report)
        check("resource_window_ms=200" in report)
    }
    @Test fun missingMeasurementsAreNotZero() {
        val trace=DiagnosticResourceTrace()
        trace.record(DiagnosticResourceSample(0,null,null,null,null))
        trace.record(DiagnosticResourceSample(1,null,null,mapOf("file" to 2),null))
        val report=trace.report()
        check("sampled_peak_pss_KiB=null" in report)
        check("fd_before=null, fd_after=2, fd_class_delta=unavailable" in report)
    }
    @Test fun rejectsInvalidOrOutOfOrderSamples() {
        check(runCatching { DiagnosticResourceSample(-1,null,null,null,null) }.isFailure)
        check(runCatching { DiagnosticResourceSample(0,-1,null,null,null) }.isFailure)
        check(runCatching { DiagnosticResourceSample(0,null,null,mapOf("file" to -1),null) }.isFailure)
        val trace=DiagnosticResourceTrace()
        trace.record(DiagnosticResourceSample(10,null,null,null,null))
        check(runCatching { trace.report() }.isFailure)
        check(runCatching { trace.record(DiagnosticResourceSample(9,null,null,null,null)) }.isFailure)
        repeat(511) { trace.record(DiagnosticResourceSample(10,null,null,null,null)) }
        check(runCatching { trace.record(DiagnosticResourceSample(10,null,null,null,null)) }.isFailure)
    }
}
