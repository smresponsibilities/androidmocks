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

The initial app prototype now includes a Compose studio, Android Photo Picker, an original generic OpenGL ES phone mesh, camera orbit/zoom, offscreen 1080p PNG readback and a labeled synthetic UV fixture. Its renderer choice and limits are recorded in [ADR 0005](adr/0005-prototype-renderer.md). B01 and the relevant feature work remain open until their build, lint, emulator and image-output evidence is retained. Hosted CI is not physical Adreno/Mali or low-memory-device evidence; M0 and the hardware-dependent M1 exit gates remain open. Keep the backlog rows open until each stated acceptance criterion is satisfied. See the [roadmap](../ROADMAP.md).
