# AndroidMocks

An independent, offline-first Android studio for turning screenshots and screen recordings into 3D device mockups.

**Status: early prototype.** The repository contains an offline Compose mockup studio with a preview-first control dock and direct orbit/pinch gestures, a generic OpenGL ES phone, three selectable original unbranded phone shapes, validated user GLB device import with a bounded local device library, visual one-tap camera pose tiles, Android Photo Picker and image share-sheet import, full-turn orbit/zoom, editable lighting and focus controls, solid and gradient background swatches, opaque or transparent PNG export in 9:16, 4:5, 3:4, 1:1 and 16:9 frames, an optional sensor-driven camera mode, camera keyframes, and app-private project recovery. The M2 and M5 additions are still under validation; GLB device import and physical-device sensor, GPU, image-quality or performance claims are not yet verified. AndroidMocks is not affiliated with PoseKit, Google, Samsung or other device manufacturers.

## Start here

- [Product specification](docs/PRODUCT_SPEC.md) and [feature parity](docs/FEATURE_PARITY.md)
- [Roadmap](ROADMAP.md) and [implementation backlog](docs/IMPLEMENTATION_BACKLOG.md)
- [Architecture](docs/ARCHITECTURE.md), [rendering](docs/RENDERING_ENGINE.md), [media](docs/VIDEO_PIPELINE.md)
- [Research and references](docs/COMPETITOR_RESEARCH.md), [technical sources](docs/RESEARCH_SOURCES.md), [decisions](docs/adr/README.md)
- [Testing](docs/TESTING_STRATEGY.md), [performance](docs/PERFORMANCE_BUDGET.md), [privacy](docs/PRIVACY.md)
- [Contributing](CONTRIBUTING.md), [security](SECURITY.md), [agent instructions](AGENTS.md)

## Intended experience

Import local media → choose a device → compose camera, lighting and background → preview → export a still image or animated video. Keep source media private. Start with independently modeled generic devices; expand only with verified rights.

## Build and checks

Open this directory as a Gradle project in Android Studio, or use JDK 17, Android SDK 35 and Gradle 8.11.1. Run `gradle --no-daemon :app:assembleDebug :app:lintDebug :app:testDebugUnitTest` for build, lint and JVM tests. Run `gradle --no-daemon :app:connectedDebugAndroidTest` with an API 35 emulator for the instrumented smoke tests. The Android CI workflow runs these checks and uploads the debug APK when successful; the separate documentation workflow remains SDK-free. See the [CI contract](docs/DOCS_CI.md) and [renderer prototype decision](docs/adr/0005-prototype-renderer.md).

Run `python3 scripts/check_docs.py`, `python3 scripts/check_android_manifest.py`, `python3 -m compileall -q scripts tests` and `python3 -m unittest discover -s tests -v` for the offline documentation and privacy checks.

Apache-2.0 for project code and docs; separately identified assets retain their own terms. See [asset policy](docs/ASSET_LICENSING.md).
