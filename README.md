# AndroidMocks

An independent, offline-first Android studio for turning screenshots and screen recordings into 3D device mockups.

**Status: Studio integration candidate.** See [shipping plan](docs/STUDIO_SHIPPING_PLAN.md). No public release or supported-device certification yet.

## Start here

- [Product specification](docs/PRODUCT_SPEC.md) and [feature parity](docs/FEATURE_PARITY.md)
- [Roadmap](ROADMAP.md) and [implementation backlog](docs/IMPLEMENTATION_BACKLOG.md)
- [Architecture](docs/ARCHITECTURE.md), [rendering](docs/RENDERING_ENGINE.md), [media](docs/VIDEO_PIPELINE.md)
- [Research and references](docs/COMPETITOR_RESEARCH.md), [PoseKit visual audit](docs/POSEKIT_REFERENCE.md), [technical sources](docs/RESEARCH_SOURCES.md), [decisions](docs/adr/README.md)
- [Testing](docs/TESTING_STRATEGY.md), [performance](docs/PERFORMANCE_BUDGET.md), [privacy](docs/PRIVACY.md)
- [Contributing](CONTRIBUTING.md), [security](SECURITY.md), [agent instructions](AGENTS.md)

## Current visual direction

**Paper** is the selected look-development target: a warm directional studio backdrop, large diagonal device composition, restrained silver reflections and readable screen content. See the [Paper reference and reproduction contract](docs/lookdev/paper/README.md) and [premium visual redesign research](docs/PREMIUM_VISUAL_REDESIGN.md). Paper is an offline reference, not a shipped or certified native scene. Native translation and visual approval remain pending.

## Intended experience

Import local media → choose a device → compose camera, lighting and background → preview → export a still image or animated video. Keep source media private. Start with independently modeled generic devices; expand only with verified rights.

## Documentation checks

Run `python3 scripts/check_docs.py` and `python3 -m unittest discover -s tests -v`. No Android SDK or network required. See [CI contract](docs/DOCS_CI.md).

Apache-2.0 for project code and docs; separately identified assets retain their own terms. See [asset policy](docs/ASSET_LICENSING.md).
