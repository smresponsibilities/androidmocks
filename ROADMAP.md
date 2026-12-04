# Roadmap

All versions are planned, not released. No deadlines are promised. Every gate needs retained test evidence; an emulator alone cannot certify hardware rendering. Dependencies are sequential except independent asset and UI research.

| Milestone | Deliverable | Exit gate |
| --- | --- | --- |
| M0 / v0.0 | Documentation and feasibility | Docs CI, decisions reviewed, four hardware spikes specified |
| M1 / v0.1 | Generic phone, screenshot, orbit, PNG | Correct UV fixture, 1080p still, pause/resume, 30 fps target on reference device |
| M2 / v0.2 | Device library and GLB import | 3 original generic shapes, asset manifest, malformed asset rejection, screen aspect validation |
| M3 / v0.3 | Camera and lighting studio | DOF focal-plane test, transparent PNG, stable color, background presets |
| M4 / v0.4 | Video textures and timeline | VFR trim, 1080p30 H.264, monotonic PTS, cancellation, no partial output |
| M5 / v0.5 | Motion and advanced scenes | Sensor absent fallback, keyframes, multi-device memory guard, project recovery |
| M6 / v1.0 | Production release | Hardware matrix, accessibility, offline audit, signed distribution, zero open release blockers |

## M0 feasibility gates

1. Render a checkerboard and one original GLB using Filament with Compose lifecycle integration; test on Adreno and Mali.
2. Produce a transparent PNG from an offscreen target with matched preview composition.
3. Decode a synthetic VFR clip to a GPU texture and export exact frame timestamps to a codec input surface. If Filament cannot expose reliable timestamps, evaluate a controlled GL bridge or a renderer adapter; do not silently record the preview.
4. Verify sustained 1080p export and resource release on a low-memory physical device. Record codec, GPU, API level and thermal conditions.

## Scope order

Generic phone before branded models; still export before video; one device before many; SDR before HDR; H.264 before alternative codecs. 2K/4K, 60 fps, alpha video, branded models, foldables and batch output are capability- or rights-gated, not release promises.

See [backlog](docs/IMPLEMENTATION_BACKLOG.md), [acceptance matrix](docs/TESTING_STRATEGY.md) and [performance targets](docs/PERFORMANCE_BUDGET.md). Update this document when scope changes.
