# AndroidMocks

An independent, offline-first Android studio for turning screenshots and screen recordings into 3D device mockups.

**Status: Studio integration candidate.** See [shipping plan](docs/STUDIO_SHIPPING_PLAN.md). No public release or supported-device certification yet. The original OpenGL prototype remains in the [decision history](docs/adr/README.md); it is not a second launcher in this build.

## Stage workflow

In **Projects → Stage projects**, set up independent screen images and choose a Stage preset or copy the light, backdrop and framing from another saved Stage. A successful copy returns to the updated preview; if the source changed, reload the choices in the chooser. Reusing a look never copies devices or images and leaves the source project untouched.

Create a three-device Stage directly, or in a two-device Stage choose **Make a three-device copy**. The copy starts with the two existing screens and a separate empty third screen. The original project and its backup stay untouched. New trio projects require format v9; older app versions cannot edit them.

Choose **Make a Cinema copy** to edit a start and end keyframe for lighting and lens blur. Set the transition time and easing; review points through it and save the chosen moment as a still. Cinema keeps the original Stage unchanged and uses format v10.

On Android 10+, **Gallery PNGs** renders square (1024 × 1024), story (576 × 1024), wide (1024 × 576) and optional 21:9 panorama (1008 × 432) stills from the reviewed saved Stage. Each frame fits the full scene; choosing export sizes does not edit the project. Select one or more to create separate Gallery files. Cancelling stops the remaining frames; previously verified PNGs stay in Gallery. **Retry unfinished PNGs** is available only if the last row is known not to have published. If visibility cannot be confirmed, inspect Gallery first. The short-lived batch receipt is not a process-death recovery receipt. This workflow does not enable public video export.

Choose **Panorama · 3 square slides** for a carousel. The app renders one full 1008 × 336 composition and splits it left to right into three 336 × 336 PNGs without stretching or overlapping pixels. A retry in the same batch reuses that readback so saved and retried slides keep the same seams. Reopening the project starts a fresh batch.

## Start here

- [Product specification](docs/PRODUCT_SPEC.md) and [feature parity](docs/FEATURE_PARITY.md)
- [Roadmap](ROADMAP.md) and [implementation backlog](docs/IMPLEMENTATION_BACKLOG.md)
- [Architecture](docs/ARCHITECTURE.md), [rendering](docs/RENDERING_ENGINE.md), [media](docs/VIDEO_PIPELINE.md)
- [Research and references](docs/COMPETITOR_RESEARCH.md), [PoseKit visual audit](docs/POSEKIT_REFERENCE.md), [technical sources](docs/RESEARCH_SOURCES.md), [decisions](docs/adr/README.md)
- [Testing](docs/TESTING_STRATEGY.md), [performance](docs/PERFORMANCE_BUDGET.md), [privacy](docs/PRIVACY.md)
- [Contributing](CONTRIBUTING.md), [security](SECURITY.md), [agent instructions](AGENTS.md)

## Intended experience

Import local media → choose a device → compose camera, lighting and background → preview → export a still image or animated video. Keep source media private. Start with independently modeled generic devices; expand only with verified rights.

## Documentation checks

Run `python3 scripts/check_docs.py` and `python3 -m unittest discover -s tests -v`. No Android SDK or network required. See [CI contract](docs/DOCS_CI.md).

Apache-2.0 for project code and docs; separately identified assets retain their own terms. See [asset policy](docs/ASSET_LICENSING.md).
