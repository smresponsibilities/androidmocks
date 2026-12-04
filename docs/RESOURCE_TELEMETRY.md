# B02-T05-S01 — Host telemetry analyzer experiment

This branch is based on verified renderer head 4df7df79, separate from active PixelCopy CI. It implements only the host analysis portion of B02-T05-S01. No device collection, lifecycle stress run, native leak measurement or hardware certification has occurred.

## Contract

Use teardown checkpoints of a single unchanged process. The CSV header is:

`cycle,pid,fd_count,entity_count,native_heap_bytes,native_pss_kb,egl_kb,gl_kb,gfx_kb,graphics_summary_kb,total_pss_kb`

Collect actual `/proc/self/fd`, EntityManager count, native heap and detailed `adb shell dumpsys meminfo -d PID` at the agreed phase. The parser uses the PSS column and keeps Graphics summary separate; do not sum overlapping categories. Missing GPU tracks are blank, not zero. Source: [Android dumpsys documentation](https://developer.android.com/tools/dumpsys#meminfo).

Analyze post-warmup cycles 10–100 with at least five checkpoints and same PID; defaults +2 FDs and 2048 KiB graphics growth are proposed diagnostic limits, not calibrated guarantees. Report endpoints, regression slope and fitted growth, extrema, and per-metric availability. Missing values are inconclusive, positive growth is suspect, passing synthetic thresholds is not leak clearance. Native heap and total PSS remain descriptive pending device-specific calibration. Process restarts and malformed inputs invalidate the measurement. Use separate runs for surface vs asset cycles and baseline instrument overhead; preserve raw observations.

```sh
python3 -m unittest discover -s tests -p test_meminfo_slope.py -v
python3 scripts/parse_meminfo_slope.py stress-telemetry.csv
```

Next: wire real device checkpoints after renderer scheduling and camera changes are verified. No production changes or extra emulator jobs on this isolated branch.

## Android 16 summary compatibility

AOSP [android16-qpr2-release ActivityThread.dumpMemInfoTable](https://android.googlesource.com/platform/frameworks/base/+/android16-qpr2-release/core/java/android/app/ActivityThread.java) emits both PSS and RSS for Graphics. The previous single-value regex silently marked the modern row unavailable. Accept the first PSS value with an optional second RSS value only within App Summary, stop at its TOTAL line, and preserve duplicate rejection and missing-value semantics. Standalone local parser regression: eight cases passed (old/new format, absent, duplicate, malformed, zero, wrong PID, and old regex negative case). These are synthetic/source-derived inputs, not observed device telemetry. Existing thresholds and device gates unchanged.

## B02-T05-S01 same-process collection pilot

Camera baseline 0b5abc52 passed both API jobs (3 instrumentation tests each). Integrate only the three additive analyzer files from 10c36c87, whose documentation suite passed 28 tests. In a fourth instrumentation test, open the original fixture six times, require actual PixelCopy and idle gates, record the global Filament EntityManager count while active, close each ActivityScenario, wait for main-thread idle and 500ms, then record PID, own /proc/self/fd directory count (includes potential transient enumeration descriptor), global entity count and Debug.getNativeHeapAllocatedSize(). Capture detailed same-PID dumpsys via UiAutomation.executeShellCommand (API21), close the returned descriptor, preserve all raw reports and metadata in debug-app cache. No production code, permission, or external storage change. The host exports partial files even after failed instrumentation and runs a strict six-cycle join; reject missing files, invalid metadata, mixed PID or lack of observed entity release. Require 4 instrumentation tests per API, retain screenshot and native crash gates. Analyze checkpoints 2–6 with uncalibrated diagnostic limits; report suspected growth and missing metrics explicitly without claiming leak clearance. Short pilot is not the 100-surface/50-asset stress test; collection success is distinct from leak-gate success. Two standalone host join tests passed locally with injected parser; exact adapter/test blobs checked before push. Full parser integration and actual Android measurements pending. Sources: [Filament v1.75.0 EntityManager](https://github.com/google/filament/blob/v1.75.0/android/filament-android/src/main/java/com/google/android/filament/EntityManager.java), [UiAutomation](https://developer.android.com/reference/android/app/UiAutomation), [Debug](https://developer.android.com/reference/android/os/Debug). Rollback: revert this bounded test-only commit.

## Descriptor attribution candidate (API26 pilot)

Run 47372847546 job 145180062395 passed all four instrumentation tests, but cycles 2–6 show 54→58 FDs (fitted +1.0/cycle), zero teardown entities, native heap +1,624,944 bytes, native PSS +2,775 KiB, total PSS +3,575 KiB. EGL/GL/Gfx tracks unavailable. Report status suspected-growth; collection success is not leak clearance. API36 still running at this checkpoint. Preserve original artifacts. Upstream [08c1f3e](https://github.com/google/filament/commit/08c1f3e0ea65f77e85fe60b18e49e9951fb3be84) explicitly fixes a missing ANativeWindow release and resulting sync_file descriptor retention. Tagged 1.75.0 Engine.cpp destroy only calls engine->destroy; nativewindow/Android.cpp acquires via ANativeWindow_fromSurface and lacks release. Tagged 1.81.0 releases only after successful destruction and driver fence completion; paused engine exception retained. Do not add a speculative JNI release or bypass AAR SDK37 requirement. Slope alone does not prove sync_file identity. Add a test-only six-sample collector control with identical shell command/close cadence but no renderer creation, followed by the existing six measured fixture cycles. Record descriptor class histograms via Os.readlink; explicit vanished category accounts for transient directory enumeration; no raw private paths, socket IDs or file contents retained. Export all raw control and fixture observations. Control excludes renderer and Activity creation, so it isolates collector overhead only, not all Activity lifecycle overhead. No hardware claim; new tests staged on isolated branch and not compiled locally. Next compare control/fixture class slopes and independently preflight SDK37 availability before choosing an upstream upgrade or bounded backport.
