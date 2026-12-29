# Pre-registered interpretation: engine/EGL pipe discrimination

**Scope:** d5b50e44e06f43771ecf7aea696a12ffbd1e7842; API36 SwANGLE; Android run [47449075795](https://github.com/smresponsibilities/androidmocks/actions/runs/47449075795). Recorded before inspecting runtime artifacts. Live state at registration: [{"id":145445923862,"status":"in_progress","active":["Strict lint (mandatory)"]}]; published artifacts: []. Host tests 47/47 and actual Android build/unit/fixture/permissions/alignment succeeded. No renderer or dependency change authorized by this record.

## Decision matrix

Numbers below are idealized slopes in emulator_pipe FDs per cycle (cycles 2–N). Analyze raw sequences, fitted slopes, baseline-to-cycle-1 change, tail, all three exact pipe labels, total observed FDs and task counts; do not round borderline slopes into a preferred hypothesis. Compare trends within each process, not absolute counts across distinct processes. Incomplete samples, timeout, ceiling stop, failed EGL operation or wrong backend mean inconclusive for that mode.

| Reused EGL | Joined EGL | Joined + release | Engine 6/25 | Tasks | Supported interpretation | Next discriminating action |
|---|---|---|---|---|---|---|
| flat | +1 | flat | +1 sustained | flat | Thread-exit behavior sensitive to explicit worker EGL release; not proof that Filament omits that call | Inspect exact v1.81.0 platform/driver shutdown and verify equivalence of EGL paths; only then prepare minimal upstream reproducer or issue. No main-thread release. |
| flat | +1 | +1 | +1 sustained | flat | Raw EGL thread-lifetime-associated retention persists despite explicit release | Trace exact guest EGL/gfxstream implementation and service identity; compare physical GPU/independent guest configuration. Do not label emulator-only or unblock stress solely on this result. |
| +1 | +1 | +1 | +1 sustained | flat | Context/pbuffer lifecycle-associated retention independent of fresh worker creation | Split context-only and pbuffer stages where valid; inspect exact node counts and EGL ownership. Node name alone does not prove ColorBuffer service. |
| flat | flat | flat | +1 sustained | rising | Retained tasks or task-lifetime mismatch is plausible | Check categories and measure process-local thread identity/lifetime across teardown; trace actual worker ownership. Task counts alone do not prove an unjoined thread. |
| flat | flat | flat | +1 sustained | flat | Raw control does not reproduce engine retention | Verify transport exposure mid-cycle; diff Filament EGL calls, shared shader contexts and native worker shutdown. Negative raw control alone cannot prove Filament defect. |
| any | any | any | early rise then plateau | flat | Finite-window plateau consistent with cache/pool | Repeat independently with longer bounded window; document ceiling and late-window slope. No automatic threshold change or resource clearance. |

Other combinations are unclassified; investigate rather than force a row. A 25-cycle sustained trend does not establish mathematical unboundedness, and flat task counts do not exclude transient threads or TLS teardown defects. Persistent engine architecture is a separate decision after causal evidence; cannot be used to clear engine destruction or physical gates.

## Known instrumentation coverage gaps

The current d5b50e4 collector observes baseline, post-cycle and +5s tail. It does **not** measure raw EGL pipes while a context is current on the worker. A flat post-teardown pipe sequence is therefore ambiguous between successful reclamation and lack of comparable pipe exposure. Before treating flat raw EGL as decisive, add a fresh-process minimal mid-cycle observation while current (same worker, checked EGL success, no private raw paths), optionally stage after unbind and before thread exit. Preserve old workload and compare instrumented vs uninstrumented results because collection can perturb timing. Do not alter the currently running commit.

The exact three pipe-node counters apply only to the new engine/EGL discrimination methods. The old full-renderer/Canvas/swapchain probes export the aggregate only; a cross-workload node comparison requires a follow-up same-snapshot split for those collectors. Task category names are heuristic; unknowns remain other; vanished task entries are explicitly counted. No thread IDs or raw names exported. Fresh instrumentation processes have different initial state, and raw Java worker threads are not identical to Filament native pthreads.

## B02-T03 parallel presentation investigation

The prior actual decoded viewport was solid on capture 1 and correct on retry. That proves the capture was blank, not its exact cause or number of vsyncs. Keep the UI label "3D frame submitted". On a separate diagnostic branch, record SurfaceFlinger layer identity, available latency/presentation timestamps and host/guest monotonic timing before the first capture; treat unsupported, empty, ambiguous layer or zero/pending timestamps as unavailable. A transaction committed listener is not a proof of display presentation. Preserve actual four-quadrant ROI pixel gate, original retry behavior and time limits during diagnosis; no fixed PNG byte threshold or extra sleep as a fix. Subsequent first-attempt acceptance must use pixel evidence on both APIs and repeated cold launches. Verify actual latch evidence before modifying production frame-readiness behavior.

## Release policy

No speculative native release, no manual ANativeWindow release, no lint suppression, no production changes, no 100-surface or 50-asset stress clearance, and no physical GPU clearance. Keep original test coverage. Download and independently SHA256-verify the artifact before interpreting; confirm actual method status, completion marker, PID, all rows, fixed-label sums, time bounds, crash and lint gates. Record actual slopes, tail and any failure with the relevant row (or unclassified).
