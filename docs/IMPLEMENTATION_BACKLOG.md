# Implementation backlog

Each item is open. Dependencies and exit criteria are mandatory. Use issue IDs when tickets are created; these are stable roadmap IDs, not GitHub issues.

| ID | Work | Depends on | Done when |
| --- | --- | --- | --- |
| B01 | Gradle/Kotlin/Compose skeleton and lockfile | M0 | Clean debug build, lint, manifest audit |
| B02 | Filament lifecycle and generic GLB spike | B01 | Adreno/Mali evidence, T02 |
| B03 | Photo import and screen UV mapping | B02 | T01, bounded decode |
| B04 | Offscreen PNG/alpha spike | B03 | T05, same framing |
| B05 | Camera controls and project reducer | B02 | T02, undo/redo tests |
| B06 | Original device asset factory and validator | B02 | T03, approved manifest |
| B07 | Lighting/background/DOF | B04 | T04, T05 |
| B08 | Video timestamp feasibility spike | B02 | T06, T07 prototype on hardware |
| B09 | Production media adapter and trim UI | B08 | VFR selection, T06 |
| B10 | Pure timeline evaluator | B05 | T08 |
| B11 | Codec export job and publish transaction | B09, B10 | T07, cancellation |
| B12 | Sensor mode and keyframe recording | B10 | T09 |
| B13 | Persistence, migration and portable project | B05 | T11, archive rejection |
| B14 | Multi-device and text layers | B06, B10 | Memory gate, T11 |
| B15 | Release and accessibility | B11–B14 | T10–T12, physical matrix |

## Current implementation status

The prototype includes an offline Compose studio with a preview-first workspace and Phone/Pose/Look/Motion/Export control sheets, quick-start scene templates, a tappable project title with rename, direct preview orbit/pinch gestures, Photo Picker and image share-sheet import, three selectable original generic phone shapes with a raised camera module generated in Kotlin, visual one-tap camera pose tiles, visual device silhouettes and aspect-correct export-frame tiles, generic OpenGL ES rendering, camera orbit/zoom, labeled UV fixture, 1080p PNG output in five social frames (9:16, 4:5, 3:4, 1:1, 16:9), editable body lighting, four solid and two vertical-gradient background presets with visual swatches, two synthetic studio-scene vignette backdrops, a checkerboard transparent swatch in the same grid, a visible focus-plane guide, screen-depth blur with adjustable focus range and transparent PNG export, and bounded undo/redo over committed project snapshots. All four workflow checks (build/lint/unit, unit-tests, documentation validation and the hosted emulator smoke suite) were green at commit 67f1580. The current M5 work adds a bounded camera-keyframe timeline, optional rotation-vector posing, app-private v2 project recovery with v0/v1 migration and a validated portable `.androidmocks` project archive with strict import rejection. The M2 import flow is wired end to end: GLB plus manifest import through the system document picker, bounded validation, app-private persistence with revalidation on load, an eight-device imported catalog merged with the built-ins, device removal, and preview/export rendering of imported geometry with one bounded body base-color texture. Renderer and M3 prototype limits are recorded in [ADR 0005](adr/0005-prototype-renderer.md), [ADR 0006](adr/0006-prototype-lighting-focus.md) and [ADR 0007](adr/0007-prototype-gradient-backgrounds.md). M0/M1 hardware gates, M2 GLB import/manifest validation, M3 image-quality evidence and M5 process-kill/physical-sensor validation remain open; hosted CI is not physical Adreno/Mali or low-memory-device evidence. Keep backlog rows open until each stated acceptance criterion is satisfied. See the [roadmap](../ROADMAP.md).
