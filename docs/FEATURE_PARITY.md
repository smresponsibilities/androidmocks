# Feature comparison

Checked 2026-12-26 against the [developer’s App Store listing and changelog](https://apps.apple.com/in/app/posekit-quick-3d-mockup/id6809371445).
PoseKit capabilities below are vendor-reported, not tested on our devices. Use its
import → compose → preview → share workflow as a reference, not its assets or
branding. AndroidMocks statuses are for [the Studio candidate](https://github.com/smresponsibilities/androidmocks/pull/8),
not shipped parity; see the [roadmap](../ROADMAP.md) for test gates.

| Workflow | Public PoseKit capability | AndroidMocks candidate or scope |
| --- | --- | --- |
| Start from media | Screenshot/recording import and picker preview | Local photo or bounded VFR selected-still review; real Android 16 picker recovery exercised on the test guest. Compact entry timing is a candidate gate; continuous moving texture stays open (T01/T06) |
| Compose a scene | Live orbit, device choices, light/focus/backdrop controls and aspect presets | Original generic 3D devices and editable composition; no claim of proprietary design, equivalent optical algorithms or device performance (T02–T05) |
| Author or reuse motion | Keyframes, per-keyframe optical/radial effects, saved projects/templates | Exact camera timing/cuts, review/trimming, named clip variants and camera-only reuse; animated optical effects, sensor and multi-device authoring open (T08/T09/T11) |
| Share a still | PNG/JPEG, current-frame and batch work | Single exact-pose still, explicit size/aspect, scoped destination and preparation cancellation; batch remains deferred (T05/T08) |
| Share motion | H.264 MP4, optional high resolution/HEVC/Live Photo | MP4 stays disabled. Exact private 720p timing has guest evidence; app-scoped Gallery readback, its rollback, user export controls and supported devices are distinct gates. Alternate codecs and formats deferred (T07) |
| Keep work private | On-device processing advertised | No app INTERNET permission in the checked APK; original assets independently licensed, project/image data app-private; release offline/privacy and OEM storage tests still required (T10/T12) |

## Repeatable workflow

On a fresh compact Studio project, tap **Frame from recording**, select the
synthetic clip, move to **Next frame**, then **Use preview as screen image**:
four user actions and no inspector scroll to start. The Android 16 gate injects
Activity recreation at the picker to verify recovery separately. Its exact-head
receipt times opening, recreation, first review and durable save separately,
and accepts only the persisted green frame at 80 ms. User-action count does not
include recreation or project launch. Then tap **Motion → Orbit reveal → End
pose → Export → Save to Gallery** without scrolling or opening image settings.
Clicks must land on a foreground Studio control with at least a 48 dp visible
target; Motion must become selected and the previous Device tab must clear.
The import receipt is recorded before
this second phase, after removing the test-only recording so export uses only
the committed local still. The test waits for a visible app-owned PNG and compares its sampled mask to
the exact native playhead and to a different initial pose. Production likewise
requires a visible row with exact byte readback, even on an acknowledged
MediaStore update. Only the attempt's still-pending row can be rolled back. It times the visible
controls and durable save separately from renderer reference captures.
Gallery review replaces the export controls without opening a second Android
window. The guest test requires the Gallery save, verified preview, **Share
image** touch and Close action to use that same window. Share rechecks the
reviewed item without rendering or saving it again, then stages a private
read-only copy of those exact bytes. Leaving Studio or beginning to dismiss
the review revokes a pending handoff. The test intercepts the Android chooser
request before a recipient can open.
Cover alignment can pin either overflowing edge of the original to the device.
Screen crop and still dimensions/format are undoable in the same order as
camera and scene edits. Changing either keeps an already-paused motion pose.
Existing Contain and centered Cover projects keep their wire meaning.
A different, test-only Gallery route measures camera-motion MP4 encoding and
verified visibility. Public MP4 remains off. Neither guest measurement is a
physical-device or timed PoseKit comparison.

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
