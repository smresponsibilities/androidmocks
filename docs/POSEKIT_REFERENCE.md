# PoseKit reference audit

Reviewed 2026-12-04. Evidence: [official listing and version history](https://apps.apple.com/in/app/posekit-quick-3d-mockup/id6809371445) (S1), [illustrated independent review, October 20, 2026](https://dailydesignchallenge.com/breakdowns/posekit/) (S2). S1 is vendor-reported; S2 documents the UI, not the implementation. Video playback was not accessible, so timecodes below are supplied by S2, not independently watched. No installed-app testing or reverse engineering. No claims about PoseKit's renderer, shaders, or private internals.

## Visual and video references

Follow source links to view original copyrighted media; do not download, hotlink into the app, redistribute, or include in release assets. These are research references only.

| ID | Reference | What to study |
| --- | --- | --- |
| V01 | [Official App Store screenshot gallery](https://apps.apple.com/in/app/posekit-quick-3d-mockup/id6809371445) | Published device compositions and feature positioning |
| V02 | [Onboarding and background selection screenshots](https://dailydesignchallenge.com/breakdowns/posekit/#a-mockup-in-a-few-taps) | Guided first successful composition |
| V03 | [Rotation/move panel screenshot](https://dailydesignchallenge.com/assets/breakdowns/posekit/0570.ef229a271b.webp) | Three rotation axes, translation, zoom |
| V04 | [Focus panel screenshot](https://dailydesignchallenge.com/assets/breakdowns/posekit/0778.29bd9fce7d.webp) | Distance, range, intensity, angle |
| V05 | [Current frame export screenshot](https://dailydesignchallenge.com/assets/breakdowns/posekit/0447.931f30bd1c.webp) | Format, size multiplier, resulting dimensions |
| V06 | [18-minute illustrated review/video landing page](https://dailydesignchallenge.com/breakdowns/posekit/) | Overall flow; page contains timestamped video links |
| V07 | [Video at 0:17](https://www.youtube.com/watch?v=qzd3h4goEHM&t=17s) | Concept |
| V08 | [Video at 5:57](https://www.youtube.com/watch?v=qzd3h4goEHM&t=357s) | Media selection |
| V09 | [Video at 9:16](https://www.youtube.com/watch?v=qzd3h4goEHM&t=556s) | Transform controls |
| V10 | [Video at 10:31](https://www.youtube.com/watch?v=qzd3h4goEHM&t=631s) | Saving a pose |
| V11 | [Video at 11:37](https://www.youtube.com/watch?v=qzd3h4goEHM&t=697s) | Background organization |

## Independent requirements derived from evidence

| ID | User outcome / evidence | Android implementation candidate | Acceptance / dependency |
| --- | --- | --- | --- |
| R01 | Fast first render, S2 | Original guided demo using synthetic media | Complete import to export without account; B03/B04 |
| R02 | Thumb-friendly precision, S2 V03 | Numeric rotation and pan/zoom, quaternion internal state | Reset exact; no gimbal singularity in scene state; B05 |
| R03 | Save and recall pose, S2 V10 | Named immutable camera/transform snapshots | Round-trip pose; apply with interruptible easing; B05/B13 |
| R04 | Canvas remains stable while changing tools, S1 v1.4.1 | Fixed viewport bounds, adaptive inspector | No unintended camera changes on panel switch; B05 |
| R05 | Editable focus band, S1/S2 V04 | Compare Filament optical DOF with directional depth-aware plane | Calibrated chart tests, no promise of equivalent algorithm; B07 |
| R06 | Lighting variants and glass reflection, S1 v1.4 | Original IBL presets, glass roughness and reflection control | UI legible at every preset; separate screen material; B07 |
| R07 | Matching background, S1 v1.1 | Local color extraction, contrast-aware gradient; no AI needed | Deterministic synthetic palette, manual override; B07 |
| R08 | Export one exact animation frame, S2 V05 | Shared frozen timeline evaluator + still render | Export frame at playhead identical geometry to video; B04/B10/B11 |
| R09 | Keyframe motion, S1 v1.2–1.4 | Holds, per-segment duration/easing, zero-duration cut, append preset, focus tracks | Frame-exact cuts and holds, test timebase; B10/B11 |
| R10 | Batch still export, S1 v1.3 | Queue up to ten items initially, isolated failures | Cancel and resume safely; no silent overwrite; after B11 |
| R11 | Landscape and store presets, S1 v1.3/S2 | Explicit source orientation, configurable Play listing sizes | No stretching, exact dimensions; B03/B04 |
| R12 | Tablets/foldable screens, S1 v1.4–1.4.3 | Original generic hinged device, per-screen IDs, hit test, adaptive host UI | Each screen independently mapped; surface recovery on resize; B06/B14 |
| R13 | 4K export option, S1 v1.2 | Query real codec/size capabilities and memory budget | Unsupported option disabled with reason; B11 |
| R14 | Import directly by tapping target screen, S1 v1.4.2 | GPU scene hit test mapped to picker action | No accidental picker from orbit gesture; B03/B06 |
| R15 | Recording indicator handling, S1 | Explicit reversible crop/mask, never covert reconstruction | Preview before export; original untouched; deferred B09 |
| R16 | On-device operation, S1 | No INTERNET permission, scoped picker, local encoding | Airplane-mode smoke with synthetic media; T10 |

## Release-history findings

The initial product description is incomplete relative to the changelog. v1.2 added camera animation and higher-resolution video; v1.3 expanded editing and batch stills; v1.4 introduced more device types, lighting and focus control per keyframe; later updates addressed import targeting, layout and lifecycle stability. These are reported capabilities, not verified performance. Hardware-specific export formats and maximum dimensions still need direct testing.

## Open questions

Measure scene quality and output color from a real device with licensed test media; confirm the focus effect's behavior under rotation without assuming its implementation; compare transparent still and video export formats; observe cancellation, memory usage and backgrounding. Do not claim matching proprietary device designs or reuse competitor pixels. AndroidMocks remains an independent original design.

## Additional verified visual references

Reopened from the illustrated review on 2026-12-04. The following images were actually displayed during source review, as were V03–V05. The linked video itself remains unplayed.

| ID | Reference | Independent design requirement |
| --- | --- | --- |
| V12 | [Onboarding preview](https://dailydesignchallenge.com/assets/breakdowns/posekit/0076.f78f24662c.webp) | Start with an original synthetic demo; allow skipping and reduced motion |
| V13 | [Background selection](https://dailydesignchallenge.com/assets/breakdowns/posekit/0202.4b2cb83bde.webp) | Keep a live scene while selecting original presets; avoid separate hidden background catalogs |
| V14 | [Aspect ratio selector](https://dailydesignchallenge.com/assets/breakdowns/posekit/0662.e0ef245692.webp) | Provide 3:4, 4:3, 9:16, 16:9, 4:5, 5:4, 1:1 and separately researched Android store presets |

Do not replicate the screenshots' layout, color scheme or copyrighted content. Use them to understand the workflow.

## Native rendering implementation handoff (B02 feasibility)

Public Filament documentation establishes suitable API candidates, not evidence that the AndroidMocks integration works. B02 code starts only after B01's build and dependency gates. Read the sources at the selected release tag before implementation: current main may differ. Use matched versions of filament-android, gltfio-android and any material compiler. Check Maven metadata, min SDK, ABI coverage and transitive dependencies; do not blindly pin the latest release.

| Experiment | Upstream reference | Required evidence |
| --- | --- | --- |
| F01 Surface and lifecycle | [UiHelper](https://github.com/google/filament/blob/main/android/filament-android/src/main/java/com/google/android/filament/android/UiHelper.java), [Android sample index](https://github.com/google/filament/blob/main/android/samples/README.md) | Engine created once per editing session, attach/detach correctly, resize/rotate without leaks, stop frame callbacks when paused |
| F02 Real 3D | [glTF viewer sample](https://github.com/google/filament/blob/main/android/samples/sample-gltf-viewer/src/main/java/com/google/android/filament/gltf/MainActivity.kt), [gltfio](https://google.github.io/filament/dup/gltfio.html) | Original generic GLB with visible side thickness, front/rear/oblique renders; no fake 2D transform or proprietary mesh |
| F03 Independent screen material | [Filament material documentation](https://google.github.io/filament/main/materials.html) | Distinct named screen node and checkerboard, four labeled UV corners correct, no stretching; unlit/emissive color fixture |
| F04 Export target | [Renderer](https://github.com/google/filament/blob/main/android/filament-android/src/main/java/com/google/android/filament/Renderer.java), [View](https://github.com/google/filament/blob/main/android/filament-android/src/main/java/com/google/android/filament/View.java) | Offscreen render target and async readback, exact output dimensions, no dependency on visible surface dimensions; B04 gate |
| F05 Transparency | [Transparent view sample](https://github.com/google/filament/blob/main/android/samples/sample-transparent-view/src/main/java/com/google/android/filament/transparentrendering/MainActivity.kt) | Separate transparent viewport and PNG alpha experiments; composite output over black and white; B04 gate |
| F06 Lifecycle stress | [Filament engine integration notes](https://google.github.io/filament/notes/gemini_android_studio.html) | Explicit native ownership, release callbacks, bounded queues, 100 attach/detach cycles, no monotonic native allocation growth |

### First prototype contract

Use a single renderer-owner thread (initially the UI thread if supported by the selected sample). Compose embeds a SurfaceView or TextureView via AndroidView, with a stable instance and explicit lifecycle disposal. UiHelper mediates native surface readiness. On surface change create or replace the swapchain safely; on resize update viewport and camera aspect together. Register a Choreographer frame callback only while active. If beginFrame returns false, skip rendering and endFrame. Stop callbacks before detaching; destroy dependent resources before their engine. Keep asset bytes alive until loading requirements are satisfied; release buffers only after documented completion. Do not call the native engine from coroutine worker threads. No video timestamps are inferred from the preview loop.

Build the first model from original geometry in meters, with separate front screen and enclosure. Use an asymmetric synthetic labeled checkerboard and known camera poses to prove true 3D, projection, texture orientation and screen readability. A passing emulator is a smoke check only: retain Adreno/Mali physical-device evidence as a separate gate. The screen and alpha export experiments must not be declared complete by screenshot appearance alone.

### Result recording

For each experiment record commit, exact Filament version, ABI, Android API, renderer backend, GPU/driver, scene fixture hash, test command, measured result, raw log or image path, and known limitations. Mark unexecuted experiments pending. If the engine fails on the target hardware, retain the failure and update the ADR with evidence; do not remove hardware or correctness gates.

## Video export feasibility handoff (B08)

Research reviewed 2026-12-04. All routes are untested in AndroidMocks; select the simplest route that meets actual decoded-frame and timestamp gates, not the one that merely generates a playable file.

| Route | Public API evidence | Decision |
| --- | --- | --- |
| A: Filament directly into codec input Surface | [Renderer Java API](https://github.com/google/filament/blob/main/android/filament-android/src/main/java/com/google/android/filament/Renderer.java) exposes setPresentationTime before endFrame; documented in terms of display scheduling and can be ignored on unsupported backends. | First minimal experiment, not yet a media PTS guarantee. Verify codec output. Avoid copyFrame SET_PRESENTATION_TIME because it uses the monotonic clock. |
| B: Filament output into explicit EGL compositor | [EGLExt](https://developer.android.com/reference/android/opengl/EGLExt) provides eglPresentationTimeANDROID; [MediaCodec](https://developer.android.com/reference/android/media/MediaCodec) supplies encoder surface and output metadata. | If A fails, validate texture or SurfaceTexture transfer, fences, color and frame ownership. Submit intended media nanoseconds before eglSwapBuffers. Do not assume cross-context texture sharing. |
| C: Media3 processing stage | [VideoFrameProcessor](https://developer.android.com/reference/androidx/media3/common/VideoFrameProcessor) supports controlled output-frame presentation. | Candidate downstream compositor or normalization stage; prove exact frame association and integration with 3D output at pinned version. API may be unstable. |
| D: bounded CPU readback | [Renderer readback API](https://github.com/google/filament/blob/main/android/filament-android/src/main/java/com/google/android/filament/Renderer.java) | Diagnostic reference only. Benchmark memory and latency before considering a production fallback. |

### Experiments and rejection criteria

- VFX01: Encode a 2-second 30 fps sequence of 60 independently numbered synthetic frames. Capture requested media time, submission time, encoded buffer PTS, and decoded frame ID. Normalize any container start offset explicitly. Reject dropped, repeated, reordered presentation frames or clock-dependent drift; codec decode order is not necessarily presentation order. Prefer disabling B-frames for the first test where supported.
- VFX02: Repeat the same timeline with deliberate 20–100 ms stalls between submissions. Compare decoded frame IDs and presentation times to VFX01. Frame spacing must follow timeline rather than elapsed wall time. If beginFrame returns false, retry the same frame with bounded timeout; never advance the timeline on a skipped submission.
- VFX03: Feed source media with known nonuniform timestamps, including a non-keyframe trim start. Seek to previous sync sample, decode forward, select the sample at or before target time, and apply crop/orientation once. Test held source frame versus newly selected frame. [Filament Stream](https://github.com/google/filament/blob/main/android/filament-android/src/main/java/com/google/android/filament/Stream.java) exposes native and acquired stream modes; verify ownership, timestamps and synchronization at the actual release tag. A frame-available callback alone does not prove that the rendered texture corresponds to the intended sample.
- VFX04: Run 10 seconds at 30 fps and 30000/1001 fps, using rational integer arithmetic. Expected frame count is the number of samples whose time is strictly below duration. Use 64-bit checked operations or exact rational arithmetic; do not accumulate rounded frame intervals. Verify codec/container timestamp quantization separately.
- VFX05: Cancel during decoder wait, GPU fence wait, encoder drain and output publication. Inject codec failure, invalid format, low storage and timeout. Release each owned resource exactly once; no visible partial export. Do not block UI or renderer owner while waiting for a callback that requires that same thread.
- VFX06: Run the chosen route on real Adreno and Mali devices, recording API, driver, backend, codec, memory, thermal and throughput. Emulator software graphics is a smoke test, not a hardware certification. Record failures and revise ADR 0002 before marking B08 done.

### Reference timing contract

For output frame n, fps numerator p and denominator q, expected media time in microseconds is floor(n * 1000000 * q / p). Requested source time is trimStartUs plus mapped timeline time, with explicit hold/loop behavior; end is exclusive. Freeze all scene parameters and deterministic shader inputs per frame. Do not use Filament's wall-clock material time for export animation. For direct Surface encoding, prove that requested PTS survives the whole render/encode/mux/decode path. If it does not, keep B08 open and test the next route.

Report the frame sequence, timestamp deltas, first/last frame, actual duration, peak PSS and failures. Keep synthetic fixtures original and independently generated. No PoseKit videos or UI frames are required for these experiments.
