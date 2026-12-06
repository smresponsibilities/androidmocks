# Fresh product and visual audit — 2026-12-06

Scope: source pinned to 8018975504b16e030894d32b4ccd280125f6f128; independently reread app source and live Actions, without using earlier parity scores. Competitor evidence: [PoseKit India listing and version history](https://apps.apple.com/in/app/posekit-quick-3d-mockup/id6809371445), v1.4.3; [20 October 2026 editor walkthrough](https://dailydesignchallenge.com/breakdowns/posekit/). App Store capability claims are not independent benchmarks. No competitor code/assets inspected. No installed competitor session or physical device run in this audit.

Actual downloaded [API26 diagnostic artifact](https://github.com/smresponsibilities/androidmocks/actions/runs/47566826430/artifacts/15952706405): fast-build-origin.txt binds source f4be30aa; fixture-1-capture-2.png is a 320x640 debug fixture with colored chart, not Studio. It proves fixture visibility, not visual fidelity. Existing instrumentation PixelCopy checks four color groups but does not retain full Studio screenshots. Add actual UIAutomation full-window captures of phone/tablet after verified rendered frames; retain mandatory files in native artifact. No synthetic UI mockup as evidence.

## Fresh findings and priorities

| Priority | Observed AndroidMocks evidence | Gap / next acceptance |
|---|---|---|
| P0 | MainActivity:118–161 PNG only; VideoExportPlan and AvcExportCapabilities not wired to consumer export | actual verified H264 job, cancel, publish, progress, output mode and dimensions; 1080p physical evidence |
| P0 | MainActivity:163 image-only picker; no decoder/trimmer | video ingress with real timestamp-based sampling and trim |
| P0 | MainActivity:334–379 restores rig and motion, not photo/fit; recycles bitmap on destroy | durable private project source, recovery/relink, process death; no silent lost media |
| P0 | MainActivity:310–313 changes device but leaves phone-distance keyframes unchanged; VideoExportPlan rejects invalid tablet distances | clamp affected distances on switch in one undoable edit, preserve timing/angle/pan; unit regression |
| P1 | MainActivity:435–592 default MaterialTheme, 5 text tabs, fixed 156dp scrolling panel and export buried | persistent Export action, compact original thumb-reachable tools, individual panel scrolling, stable canvas; actual 360dp/large font/landscape screenshots |
| P1 | MotionPanel numeric index chips, 5 hold/transition choices, two presets | visual keyframe strip, reorder/duplicate, exact timing, inline scrub/play; return to selected keyframe, reusable user motions |
| P1 | Camera gestures + 4 static compositions, no roll control or saved pose | independent rotation/roll, accessible numeric controls, pose thumbnails and one-tap save |
| P1 | StudioFocus 3 fixed modes; no per-frame focus | verify optical results, adjustable strength/target, per-keyframe focus after video baseline |
| P1 | Six solids and three gradients as text; no custom background or screen reflection | visual swatches, bounded custom color/image/palette, optional glass finish with screen-color oracle |
| P1 | Generic phone/tablet/slab, original meshes; no actual premium-output comparison | original finish variants, synthetic polished app screenshot corpus, exported samples on physical GPU; do not copy branded geometry |
| P1 | StillPng only PNG; gallery/SAF, no JPEG or direct share | explicit opaque JPEG, share chooser, safe cancel/failed provider and exact output dimensions |
| P2 | No multi-device, sensor motion, batch, high-end codecs | after core workflows; do not promise portable HEVC alpha |

PoseKit release history confirms direct media tap (1.4.2), stable panel layout (1.4.1), screen reflection and per-keyframe blur (1.4.0), batch and per-segment cuts (1.3.1), 4K claims and screenshot picker (1.3). Walkthrough demonstrates onboarding, compact switching panels, axis sliders, move pad, saved poses, separate current-frame/video share. Its background menu separation was criticized; avoid copying that. Android native picker cannot promise identical filtering. India Pro listing INR 1299, no assumptions about billing cadence or conversion.

## Release plan
1. Finish current codec diagnostic on both APIs, independent decoded markers, 1080p job, actual media ingress, private project recovery.
2. One cohesive editor redesign after capture: persistent top export, original compact tool rail and panels, stable aspect viewport, actual motion timeline, portrait/landscape layouts. Do not add more tabs to the 156dp panel.
3. Validate real product screenshots and exports with same synthetic app screenshot, baseline front/hero/detail/tablet poses; measure import-to-preview/export, p50/p95 render timing on named physical hardware, accessibility and failure handling. No performance claim without test.
4. Differentiators after first complete product: Android-specific devices with independent geometry, Play framing, optional offline palette, no accounts; not iOS-specific indicator hiding.

Immediate bounded changes included here: preserve safe keyframes across device switch and undo, persistent export shortcut, tab saved across Activity recreation, per-tab reset scroll state, full-window Studio screenshot evidence. These are not a complete redesign. No claim that current build passes new tests; prior native and current fast runs remain separate.
