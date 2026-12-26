# Feature comparison

Checked 2026-12-26 against the [developer’s App Store listing and changelog](https://apps.apple.com/in/app/posekit-quick-3d-mockup/id6809371445).
PoseKit capabilities below are vendor-reported, not tested on our devices. Use its
import → compose → preview → share workflow as a reference, not its assets or
branding. AndroidMocks statuses are for [the Studio candidate](https://github.com/smresponsibilities/androidmocks/pull/8),
not shipped parity; see the [roadmap](../ROADMAP.md) for test gates.

| Workflow | Public PoseKit capability | AndroidMocks candidate or scope |
| --- | --- | --- |
| Start from media | Screenshot/recording import and picker preview | Local image and bounded VFR selected-still review implemented; stable native picker/recovery and moving texture still open (T01/T06) |
| Compose a scene | Live orbit, device choices, light/focus/backdrop controls and aspect presets | Original generic 3D devices and editable composition; no claim of proprietary design, equivalent optical algorithms or device performance (T02–T05) |
| Author or reuse motion | Keyframes, per-keyframe optical/radial effects, saved projects/templates | Exact camera timing/cuts, review/trimming, named clip variants and camera-only reuse; animated optical effects, sensor and multi-device authoring open (T08/T09/T11) |
| Share a still | PNG/JPEG, current-frame and batch work | Single exact-pose still, explicit size/aspect, scoped destination and preparation cancellation; batch remains deferred (T05/T08) |
| Share motion | H.264 MP4, optional high resolution/HEVC/Live Photo | MP4 disabled until full native output, exact PTS and cancellation/cleanup are measured; alternate codecs and formats deferred (T07) |
| Keep work private | On-device processing advertised | No app INTERNET permission in the checked APK; original assets independently licensed, project/image data app-private; release offline/privacy and OEM storage tests still required (T10/T12) |

## Evidence boundaries

- The [Android codec buffer metadata](https://developer.android.com/reference/android/media/MediaCodec.BufferInfo)
  and [muxer contract](https://developer.android.com/reference/android/media/MediaMuxer) distinguish reported PTS from decoded frame identity and require the real output order to be checked.
- [Filament at the pinned tag](https://github.com/google/filament/blob/v1.81.1/android/filament-android/src/main/java/com/google/android/filament/Renderer.java)
  documents display scheduling and renderer readback; neither proves composed
  video timing. Measure it separately.
- The [Android document picker](https://developer.android.com/training/data-storage/shared/documents-files)
  grants access to specific items, not a promise that an OEM provider atomically publishes or supports readback.

The [source audit](POSEKIT_REFERENCE.md) preserves historical visual/workflow
observations and [implementation notes](POSEKIT_PARITY.md) describe the actual
controls and their test limits.
