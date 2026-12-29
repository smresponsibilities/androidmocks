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

## First implementation PR

B01 only: choose compatible dependencies, create minimal Compose screen, pure model types, CI build/lint/unit and emulator launch; do not add fake renderer or assets. B02 then proves actual rendering. Keep spike branches disposable; record failures and decision changes in ADRs. See [roadmap](../ROADMAP.md).

See [reviewed executable master roadmap](MASTER_ROADMAP.md) and its machine-readable ticket ledger for the expanded implementation sequence.

The original GLES prototype validated the Compose import, orbiting phone, lighting/focus controls and PNG export. Its historical scope is recorded in [ADR 0005](adr/0005-prototype-renderer.md) and [ADR 0006](adr/0006-prototype-lighting-focus.md). Track this integration candidate in the [Studio shipping plan](STUDIO_SHIPPING_PLAN.md). Neither hosted emulation nor the predecessor prototype certifies physical devices.
