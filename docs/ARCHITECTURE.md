# Architecture

## Proposed modules

| Module | Responsibility | Dependencies |
| --- | --- | --- |
| app | Compose navigation, lifecycle, dependency wiring | feature modules |
| core-model | Immutable Scene, MediaRef, Camera, Timeline, ExportSpec | Kotlin only |
| core-project | Repository, schema, Room index, atomic persistence | core-model |
| core-render | Renderer interface, frame requests, capabilities | core-model |
| render-filament | Filament engine, assets, material instances, swapchains | core-render |
| core-media | Import, metadata, decoder and frame provider | core-model |
| core-export | Jobs, output transaction, image/video encoder adapters | core-render, core-media |
| feature-editor | Reducer, gestures, timeline, accessible controls | core interfaces |
| feature-library | Projects, device library and import UI | core-project |

State flow: UI intent → reducer → immutable state → render command → renderer-owned thread → frame/status. Disk and codec work use bounded workers. Only render thread mutates native scene resources; adapters expose explicit close and lifecycle events. Compose recomposition must not allocate an engine. Use a single engine per active editing session initially; separate preview/export views or serialize operations if GPU ownership conflicts.

## Interface contracts

`Renderer.prepare(scene, assets)`, `render(FrameRequest(timeUs, width, height, quality))`, `capabilities()`, `close()` are conceptual interfaces, not implemented API. `FrameProvider.frameAt(timeUs)` returns a timestamped texture handle with explicit lifetime. Export freezes an immutable scene snapshot and references media hashes; cancellation transitions Running → Cancelling → Cancelled, disposing resources in reverse order. Failure results carry typed reason and suggested remediation, not private URIs.

## Platform choices

Kotlin, Compose, Filament/gltfio, Room and serialization are candidates. API 26 is a proposed floor, contingent on library manifests and physical tests; choose target SDK against current Play rules at implementation. Pin compatible dependency versions after M0, with lockfiles and verification. Compare SurfaceView vs TextureView clipping, alpha and compositing. Do not introduce JNI until surface/PTS needs are demonstrated. See [ADR index](adr/README.md).

## Acceptance

Pure reducer and timeline tests run without Android. No cyclic module dependency. Rotation, backgrounding, surface recreation and process death are tested. The same scene and timestamp produce equivalent preview/export composition within defined tolerances.
