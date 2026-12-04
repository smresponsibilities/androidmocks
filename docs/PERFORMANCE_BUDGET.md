# Performance budget

All numbers are provisional acceptance targets, not measurements. Reference matrix must include at least one lower-memory Android device, one Adreno and one Mali physical device, and API floor plus current Android version where feasible. Record exact model/API/GPU/driver, thermal state, scene, codec and build SHA.

| Metric | Initial target | Method |
| --- | --- | --- |
| Preview | p95 frame time at most 33.3 ms at 1080-class viewport on reference midrange | 60-second scripted orbit, warm-up excluded |
| Touch response | p95 under 100 ms | input-to-visible instrumentation |
| Cold editor launch | under 3 s for empty project on reference midrange | macrobenchmark, 10 runs |
| Still export | 1080-class under 5 s on reference midrange | 10 runs including encoding |
| Video export | 10 s 1080p30 clip under 30 s on reference midrange | median/p95, cold and warm |
| Memory | peak app PSS target under 350 MiB for one-device 1080p still | dumpsys and native resource counts |
| Lifecycle | no monotonic leak over 100 recreate/import cycles | compare post-idle baselines, investigate above 10% growth |

## Budget management

RGBA8 3840×2160 requires about 31.6 MiB per buffer, before depth, mipmaps, decoder/encoder and driver allocations. Estimate all concurrent resources; avoid unbounded readbacks and cached full-resolution frames. Default preview scale adaptive; do not alter export size without consent. Cap scene complexity, release inactive media, and degrade shadow/DOF preview quality before reducing input responsiveness. Use Perfetto/Android profiling, GPU counters where available, memory and thermal logs. Record regressions and adjust target only with evidence and ADR.
