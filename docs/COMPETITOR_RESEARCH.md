# Competitor research

Research snapshot: 2026-12-04. Based on public product descriptions, not installed-app testing, proprietary implementation access or performance measurements.

## PoseKit (iOS)

The [App Store listing](https://apps.apple.com/in/app/posekit-quick-3d-mockup/id6809371445) describes recent iPhone models, interactive 3D framing, depth of field, motion-driven posing, still/video sources, local trimming, background choices and social aspect ratios. It advertises local processing and still/video exports, including HEVC alpha on iOS. The public [PoseKit site](https://posekit.io/) additionally advertises local agent-driven rendering and camera keyframe animation. This is vendor-reported functionality, not proof of implementation choices or Android portability.

Public independent projects were used only as UX and scope references. [Mockup3D Studio](https://github.com/thebigskyz/mockup3d-studio) (MIT) documents selectable device models, one-click angle presets, social export frames, templates and keyframe editing in a browser renderer. AndroidMocks implements its own original Kotlin/OpenGL shapes, angle presets and export frames; no code, models, HDRI or artwork from that project were copied.

## Alternatives and differentiation

Compare browser-based mockup editors, static frame generators and desktop Blender workflows during M0. They may excel at quick templates, collaboration or fine control; do not claim a feature gap without evidence. AndroidMocks targets local native 3D, generic Android proportions, accessible manual controls, documented asset rights and reproducible video timelines. A broader competitor benchmark remains open: collect date, version, platform, pricing source, three identical tasks, export restrictions and results; obtain permission for any shared screenshots.

## Listing addendum 2026-12-26

The public listing now also advertises device color variants, lens blur with adjustable focus distance, range, strength and direction, automatic screen-recording-dot cleanup, bundled studio-scene backdrops, PNG/JPEG up to 3x, 2K and 60 fps pro exports, and an MCP/CLI agent integration for the Mac build. In independent terms, AndroidMocks implements adjustable focus distance, strength (blur amount) and range, and synthetic studio-scene vignette backdrops; blur direction, recording-dot cleanup and agent integrations remain out of scope for the offline Android prototype and are not parity claims. The physical-device and codec claims stay gated by the roadmap.

## Clean-room method

Record public requirements in independent terms. Do not decompile the competitor, copy its layout, brand, screenshots, shaders or models. Prefer original asset geometry. Revisit market assumptions before v1.0; avoid marketing claims until demonstrated. See [feature parity](FEATURE_PARITY.md).
