# PoseKit competitive parity — 2026-12-06
## Evidence and scope
Public official [App Store listing and version history](https://apps.apple.com/in/app/posekit-quick-3d-mockup/id6809371445) (1.4.3 observed) and independent [October 20 editor walkthrough](https://dailydesignchallenge.com/breakdowns/posekit/). The listing's feature paragraph lags its version history; 4K, batch, keyframes, dual-device and more recent import changes are release-note claims. No installed PoseKit benchmark, source inspection, bundle extraction, or proprietary asset reuse. AndroidMocks status is exact-source engineering evidence, not subjective visual equivalence. Platform differences matter.
## Product benchmark and work map
| Capability | AndroidMocks status / gap | Existing ticket | Shipping priority |
|---|---|---|---|
| Quick import and direct screen tap | Native image picker verified; tap picking, cancel and landscape UX incomplete | B03-T01/02, B05-T03 | v1 |
| Stable live canvas | Retained engine; fixed-height tabs rather than adaptive compact panels | B05-T03 | v1 |
| Numeric rotate X/Y/Z, pan and zoom | Orbit/pan/zoom and four presets; roll, numeric editing, saved poses absent | B05-T02/03, B13-T01 | v1 |
| Device finish and realistic glass | Three original meshes; optional screen reflection and finish variants absent | B06-T01, B07-T01 | polish |
| Background presets and image palette | Six solids, three gradients; local palette and background import absent | B07-T03-S03 | v1 basic; palette follow-up |
| Lens blur | Off/Subtle/Portrait candidate aa04028; arbitrary focus range/direction and per-keyframe variation absent | B07-T03-S01, B10-T01 | v1 basic |
| Shadow and color | Native PCSS self-shadow candidate; transparent ground catcher distinct | B07-T02 | nonblocking polish, alpha safety mandatory |
| Keyframe animation | Not shipped; per-segment easing, transition/hold, cuts and motion library in competitor | B10-T01/02 | critical next |
| Still at current frame | PNG works; exact playhead integration and JPEG absent | B04-T03, B10-T02-S02 | v1 |
| Video export | No product codec path yet; H264 1080p30 first | B08, B11 | critical |
| Screen recording input | Pending VFR, crop/rotation/trim | B09 | v1 after encoder |
| Share/batch | Gallery/SAF; share sheet and bounded sequential batch absent | B04-T03, B11-T02, B13 | share v1; batch later |
| 60fps/2K/4K, HEVC alpha | Capability contingent; no portable alpha promise | B11-T01 | later |
| Motion sensors, multi-device | Not shipped; no iOS-specific recording indicator replication | B12, B14 | later |
| Offline and accessibility | Scoped media, no INTERNET; physical GPU and accessibility gates open | B15, SEC, QA | release gate |
## Priorities and measurable acceptance
- Slice 5 first: immutable integer-time keyframes, per-segment duration and hold, deterministic cut semantics (zero transition chooses destination at boundary), shortest-arc quaternion interpolation, bounded easing, play/pause/scrub, saved motion append and still at exact playhead. Golden tests on endpoints, duplicate timestamps, overflow, frame sampling and repeatability. Do not block timeline on optional shadow catcher.
- Slice 6: actual hardware H264 1080p30 via existing ADR, one clock and verified PTS/visual markers; show dimensions, progress, cancellation, private staging and publish only after validation. Query size/rate and actually encode before enabling higher modes. No silent fallback.
- Slice 7: local video ingress with VFR timestamps, bounded trim and orientation; use same scene clock. No general indicator-removal claim.
- Slice 8: process-death-safe local project, share sheet, saved poses, usability and signed physical matrix. Defer multi-device, sensor recording, batch and high-end codecs until baseline reliable.
- Proposed benchmark (not measured): synthetic screenshot, open picker to first preview and first PNG; target <=5 deliberate taps after launch, median task <=20s excluding picker/provider waits on a named device; report p50/p95 and cold/warm separately. Test 10 repeated panel transitions, stable viewport bounds and one engine; measure frame timing with Macrobenchmark/Perfetto where supported. Use physical Adreno/Mali, record device/OS/thermal state and input/scene. Record actual metrics rather than invented comparison to PoseKit.
- Visual corpus: same original chart and scene for solid/gradient, orbit presets, landscape and portrait, HDR, shadows, DOF and transparent export. Verify unlit color, alpha on black/white, silhouette and orientation; compare preview and decoded output. Capture actual screenshots; no AI mockup as evidence.

### B14 dual-device and B11 encoder release boundary

The [private two-device manifest and rollback contract](PROJECT_FILE_FORMAT.md) is
the only input format for the fixed-stage preview candidate. The read-only loader
verifies each slot's source and allocates two capped screen textures, without a
writer lease or a selection change. The isolated Filament scene attaches two
separate device assets, positions them side by side and uses a fixed front camera.
The installed native `FixedStageNativeTest` checks both halves of a rendered
frame after reopening a v8 document and after replacing the second screen. It
also requires a missing second blob to fail without changing the manifest. These are exact-candidate test contracts. The separate still-preview editor
below adds named projects and slot controls, not Gallery export, multi-device
motion, or an MP4 release gate.

The existing test-only AVC exporter uses an isolated Filament session bound
directly to the MediaCodec input surface, sets integer frame presentation times,
then drains to a private MP4 and verifies it before Gallery publication. It is
not the still readback path or a second EGL blit. [Filament #10698](https://github.com/google/filament/issues/10698)
describes a vendor OMX crash when a swap chain requests display timestamps from
an encoder surface. [Fix #10832](https://github.com/google/filament/pull/10832)
landed upstream; pinned v1.81.1 contains the SurfaceFlinger guard in its
[OpenGL](https://github.com/google/filament/blob/v1.81.1/filament/backend/src/opengl/platforms/PlatformEGLAndroid.cpp)
and [Vulkan](https://github.com/google/filament/blob/v1.81.1/filament/backend/src/vulkan/platform/VulkanPlatformSwapChainImpl.cpp)
paths. This is source evidence, not proof on the app's physical codecs. Keep
public MP4 disabled until physical runs bind the exact app/codec, decode
expected pixels and timestamps, confirm cancellation leaves no file or pending
Gallery row, and prove retry cannot overwrite the earlier export. Use the
existing APK ELF/ZIP alignment check and distinguish real 16 KiB device
execution from package alignment alone.
## Evidence at intake
- Geometry https://github.com/smresponsibilities/androidmocks/actions/runs/47550219837, HDR https://github.com/smresponsibilities/androidmocks/actions/runs/47558428874: API26/36 each 19 tests passed. First capture retry is not first-frame certification.
- Combined gradients and device shadow build https://github.com/smresponsibilities/androidmocks/actions/runs/47563306228: strict lint/build/asset/alignment gates green; native https://github.com/smresponsibilities/androidmocks/actions/runs/47563719766: in progress at audit; no success claim.
- DOF candidate aa0402824bb117ac89597aa548184ab7ea3af619: commit exists, not branch head; no CI claim.
- Locks review #5, physical GPU, signing and release approval remain open. Preserve existing 142-ticket graph, no mass issue creation or blanket closures.
## Android reference contracts
- [Photo picker](https://developer.android.com/reference/androidx/activity/result/contract/ActivityResultContracts.PickVisualMedia): scoped image/video selection, feature availability; do not promise screenshot-only filtering where provider does not expose it.
- [Codec capabilities](https://developer.android.com/reference/android/media/MediaCodecInfo.VideoCapabilities), [MediaCodec](https://developer.android.com/reference/android/media/MediaCodec), [MediaMuxer](https://developer.android.com/reference/android/media/MediaMuxer.html): size/rate support is not successful encode, verify actual output.
- [Frame timing](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-metrics), [Compose performance](https://developer.android.com/develop/ui/compose/performance): measure UI and native rendering separately.
- [Play screenshots](https://developer.android.com/google/play/requirements/screenshots-android-cli): store-oriented framing must not be marketed as automatic compliance.

## Native gate correction — 2026-12-06

Run [47563719766](https://github.com/smresponsibilities/androidmocks/actions/runs/47563719766) at b9206fd failed both jobs. API26: Studio 5/5, fixtures 7/7, native/stress 9/9, but smoke script required exactly 3 Studio tests. API36: Studio 3/5; gradient and contact-shadow transparent corner tests expected alpha 0 and received 1 (lines 169, 194); fixtures 7/7 and native/stress 9/9. Pinned Filament [inline_dithering.fs](https://github.com/google/filament/blob/v1.81.1/shaders/src/inline_dithering.fs) explicitly dithers alpha with triangle noise /255 and [colorGrading.mat](https://github.com/google/filament/blob/v1.81.1/filament/src/materials/colorGrading/colorGrading.mat) applies it. This explains the one-LSB symptom; disable dithering only for transparent offscreen export, not preview/opaque, retain exact alpha assertions, add all four corners to baseline transparent PNG test. Fix expected suite count to 5, retain runner exit and crash checks. No pixel threshold/clamp, no waived failures. Actual corrected native result pending. Hold DOF until this gate passes.

## R03 — project camera bookmarks (Studio candidate)

Camera → Saved poses stores up to eight named angles in the current project.
Use an angle after changing the lighting, backdrop, device or framing. Only the
camera moves; a different device may clamp its distance to its safe range.
Save, recall and removal enter the same Undo history as other camera edits.
“Add motion keyframe” stays a separate action: saving a bookmark does not
create a timeline. Bookmarks are unavailable during playback or scrubbing.
They use no media permission, network, or new renderer resources.

Schema 5 persists only the name and numeric rig of each bookmark in the private
project manifest. Schemas 1–4 open with an empty shelf. Unknown fields, duplicate
names, invalid rotations and over-capacity lists are rejected, not truncated.
This is immediate recall, not eased camera playback or global preset sharing.
No physical-device or emulator verification is claimed by these model checks.

Local receipt (this candidate): OpenJDK 21, Kotlin CLI 2.3.0 and JUnit 4.13.2
ran 67 JVM tests including all core-model tests, the real project storage
tests, and a host invocation of the Android JSON migration/backup check using
the standalone Android JSON implementation. All 104 host Python tests passed.
The Gradle wrapper could not download the pinned distribution and no local
Android SDK/emulator was available. The added Activity recreation assertions
were not run. Roll back the commit as a unit; earlier builds reject projects
already written as v5 instead of silently erasing their bookmarks.

## Studio looks — one-edit styling

Open **Light → Studio looks** to apply Classic, Paper, Amber, or Night. The
recipes combine the existing backdrop, light, finish, shadow, focus and screen
reflection controls. They leave the model, camera, named poses, motion, canvas
and imported image alone. One Undo restores the complete previous look,
including an image-derived custom backdrop. Editing a component makes the
current look Custom unless it exactly matches a recipe. Transparent PNG
settings stay intact and omit the configured backdrop as before.

The project format still stores the resolved values, not a preset identifier.
Existing projects need no migration. New controls neither request permissions
nor expose MP4. Model tests cover matching, individual overrides, preserved
composition, and one-step undo/redo. The Studio instrumentation path clicks
Paper from the actual Light panel and checks a durable project round trip
with its original screen art and named pose; native rendering must be
validated separately on a supported emulator or device.

## Motion authoring — exact timing and pose insertion

The Motion panel steps forward and backward over the same integer 30 fps
sample times as the export plan. End pose is a separate preview position, not
an extra output frame. Scrubbing and stepping do not edit a project. Select
**Set exact timing** to apply a hold and outgoing transition together using
seconds with up to six decimal places; a final pose has no outgoing transition.

Pause between existing poses, then use **Insert pose at playhead** to start
editing that exact view without extending the sequence. The editor splits a
hold or subdivides the authored [cubic easing curve](https://www.w3.org/TR/css-easing-1/#cubic-bezier-easing-functions);
it does not restart the same easing preset on both sides. Existing cuts,
the 128-pose cap, and subdivisions that cannot fit the current bounded curve
format are left unchanged. The insertion and camera change form one undo
entry. Existing project files, privacy and still export stay unchanged.
Native motion-to-MP4 remains disabled; these editing controls do not certify
the Android encoder or renderer.

## Motion storyboard — reorder, duplicate and reverse (B10)

Open **Motion → Organize poses** to move the selected pose earlier or later without
using a drag gesture. Its camera and hold move together; outgoing transition
durations and curves stay in sequence order. This does not change total runtime.
**Duplicate pose** adds an editable copy with a quarter-second hold before the
same outgoing motion. The 128-pose and five-minute limits are enforced before any
edit. **Reverse sequence** keeps each camera's hold and mirrors nonlinear motion
using the [cubic easing control points](https://www.w3.org/TR/css-easing-1/#cubic-bezier-easing-functions).
At an instantaneous cut the destination still wins at the exact timestamp in
both directions. A cut is not converted into a transition.

Each command is one scene undo and keeps the affected camera selected. The
existing JSON format, privacy boundary, still export and integer frame clock
are unchanged. Changes are only offered in edit mode, not during playback,
scrubbing or export. The text buttons wrap at narrow widths and complement
rather than replace the proportional timing track. Native motion-to-MP4 is
still disabled; interpreting the timeline in the model is not encoder proof.

## Motion review — isolate and repeat a selected move (B10)

**Selected move** previews only the selected camera pose’s hold and outgoing
transition; the highlighted time window and exact positions stay visible on
the normal timeline. An instantaneous cut with no hold is not playable as a
standalone window. **Whole motion** returns to the full sequence. **Repeat
preview** wraps on the exclusive end rather than showing the end pose every
loop. An ordinary one-shot still finishes at the exact destination, including
right-continuous cuts. After a pause, Play resumes an in-range cursor or
restarts at the selected window’s first instant. The full project remains
scrubbable.

These controls are session-only. The clock still uses [Android’s frame time](https://developer.android.com/reference/android/view/Choreographer.FrameCallback);
preview does not write poses, change existing still export, or alter the
sequence’s export timestamps. Changing inspector tabs, opening the Library, or leaving the app pauses the
preview. Opening another project does not carry over preview scopes or start
playback. Native MP4 remains disabled.


## Give the whole motion an exact length (B10-T02)

In **Motion → Set motion length**, enter the intended total seconds for a
short product loop or a longer reveal. The sheet previews the number of
positions on the existing 30 fps editor grid. This is an authoring edit, not
[preview playback speed](https://www.w3.org/TR/web-animations/#setting-the-playback-rate)
or a promise that MP4 is available. The end pose stays a separately inspectable
position outside the sampled half-open range.

The edit rescales cumulative boundaries to integer microseconds. Existing
cuts remain cuts; nonzero holds and moves remain nonzero. Camera poses, easing,
the selected pose, the dormant last transition, and the existing still recipe
are unchanged. The whole move is saved in one ordinary undoable scene edit,
with no new project schema. A target shorter than one microsecond per active
piece is rejected rather than flattening action into zero-length cuts; five
minutes remains the ceiling. Below frame scale, preserving a piece in the
model does not imply the 30 fps grid samples it.

The UI reuses the numeric [Compose text field](https://developer.android.com/develop/ui/compose/text/user-input)
and the editor's existing decimal-separator parser. The host suite tests
exact cuts, curve/path agreement at proportional times, cumulative rounding,
128-pose bounds, hundreds of generated timelines, frame steps, and undo.
The native-JSON persistence test is built into the APK but is not a device UI
or MP4 receipt.

## Jump to an exact preview position (B10/T05)

Use **Jump to playhead** to preview an exact timestamp or a numbered editor
frame. The slider and Previous/Next still use the 30 fps grid. Seconds can land
on a cut between sample positions without snapping. Frame numbers start at one
and refer only to the sampled half-open range; the end pose is still available
via Seconds or End pose. Invalid and out-of-range entries are refused rather
than silently moved to the first or last frame.

Jump is preview-only. It neither updates the selected pose nor rewrites the
camera, saved timing, or project manifest. The Export sheet shows the exact
same timestamp, including fractional digits that the old two-decimal label
hid. The renderer and supported formats are unchanged. Host regressions check
an off-grid right-continuous cut, all 9,000 positions in a maximum-length
motion, invalid input, and the deliberately separate end pose; the APK build
is not a native pixel or picker receipt.


## Review a custom in/out range (B10/T05)

**Motion → Set preview in/out** accepts exact seconds for an arbitrary range.
While paused, use the current playhead for either point or enter it directly.
Confirming cues the in point without autoplay. Jump to in/out can inspect
those stills, and the timeline highlights the active range. One-shot review
shows the out pose; Repeat stays in the half-open range and never flashes the
out boundary. Whole motion and Selected move remain available.

This is a session-only review setting, not a timeline trim or MP4 export
setting. It uses the existing [Choreographer clock](https://developer.android.com/reference/android/view/Choreographer.FrameCallback)
and exact microsecond evaluator. Edits that replace the authored sequence,
including retiming, drop the custom range instead of borrowing it for an unrelated
sequence. Projects, keyframes, still recipes, and video sample timestamps are
unchanged. Host tests cover off-grid cuts, very long loop stalls, stale
sequences and invalid ranges; native Studio UI execution remains unverified.

## Turn the reviewed view into the editable camera (B10/T05)

Pause on a useful frame, then choose **Use preview as camera**. Studio leaves
preview at that exact camera, so you can adjust the composition or save a still
without returning to the previous angle. The separate **Insert pose at
playhead** action still edits the motion. Taking the view changes only the
scene camera and its rig: the original timeline, pose shelf, custom review
range, look and output recipe remain unchanged. A changed camera is one
undoable scene edit; using the already-selected view does not add an undo step.

The preview viewport and the editable-camera action share the same exact
sample evaluator. Stale timelines and out-of-range timestamps are refused
rather than clamped to a different view. Host tests cover interpolated
sub-frame views, a right-continuous cut, the terminal pose, scene isolation and
undo; neither new action enables MP4 or certifies native rendering.

### Author only the reviewed interval

Review the custom in and out points first, then choose **Keep only this range**
and confirm to trim the camera timeline in this project. The result starts at
zero, preserves camera pacing and cuts inside the interval, and includes the
exact out pose for preview. It does not change the base camera, imported media,
still settings, or saved poses. One Undo restores the original camera motion
during the current editing session. If the project format cannot represent a
cropped easing curve without distortion, Studio leaves the original alone.
Confirmed in JVM model tests; Android Studio UI is build-checked, not newly
device-certified. This does not enable MP4 export.


**Save range as project** is the non-destructive alternative. Give the clip a
fresh name and select setup-only or the existing private screen image. The
new project keeps the original camera, look and still settings. Its motion
starts at the range’s first pose. Creating it does not switch away from or
overwrite the source. A missing image never silently changes a full-copy request into a
setup-only copy. No copying of the original provider URI or external upload.


### Reuse a camera motion without bringing its project along

In **Motion → Use saved camera motion**, select another local project to review
its number of poses and duration before replacing the destination’s motion.
The source manifest is only read; no image decode, edits, selection change
or recovery write. The destination device retains its look and image; keyframe
zoom is clamped to its supported range where necessary and reported in the
review. The edit does not start playback and is one Undo. A stale editor,
device or prior sequence cannot accept an old confirmation. Build and
model/storage checks are not native Studio UI verification.


### Bind screenshot import to the editor that asked for it

The [Android Activity Result API](https://developer.android.com/training/basics/intents/result)
can deliver a result after Activity recreation. Each screenshot request now
owns a fresh registry key and is bound to its exact open project and prior
image. Invalid URI schemes, old callbacks and late decode completions cannot
replace a different image. Recreation retains only a short list of opaque
keys to discard old results; it does not save the picker URI or resume an
import. If a retired selection returns, choose the screenshot again. Local
transaction tests and Android build checks do not certify a real OEM picker
or renderer.


### Keep a Gallery image when the final acknowledgement is lost

A Gallery still is byte-verified while its MediaStore row is
[pending](https://developer.android.com/training/data-storage/shared/media#toggle-pending-status).
A pre-publication write or validation failure can still remove the app-created
pending output. After the visibility update is attempted, failure to receive
an acknowledgement does not authorize deletion. Studio confirms only the
original output URI and rereads the bytes if that row reports published.
Otherwise it reports an unconfirmed save and prompts the user to check the
AndroidMocks album before retrying. An unconfirmed pending row is left to
MediaStore's normal expiration; this is not an app startup journal. Files
export keeps its independent provider handling. The Android provider test is
built but does not constitute native device acceptance unless run.


### Keep a Files destination bound to the still that opened it

Files export ties each [CreateDocument result](https://developer.android.com/reference/androidx/activity/result/contract/ActivityResultContracts.CreateDocument)
to one opaque ticket and its exact encoded still. Configuration changes can
retain that in-memory request; after process death, restored results are
discarded rather than offered to a newer export with the same format.
AndroidMocks saves no destination URI or encoded pixels in its export state.
An expired selection
cannot write or remove a file, including an empty placeholder created by a
provider; issue a fresh export. Gallery and Sharesheet behavior are unchanged.


### Verify the actual private Sharesheet copy

A share is byte-verified before Studio offers it. A separate
receipt outside the [Android FileProvider](https://developer.android.com/training/secure-file-sharing/setup-sharing)
root records the exact length and checksum; the shared URI stays random.
Metadata checks are lightweight. Before returning a read descriptor, the
provider checks those exact bytes on a [duplicate of that descriptor](https://developer.android.com/reference/android/os/ParcelFileDescriptor#dup(java.io.FileDescriptor))
and rewinds it. A changed, missing or expired copy is refused even if the
replacement has the same size. Gallery and Files are unaffected. Native
descriptor verification remains a separate Android instrumentation gate.


### Custom motion timing on the Studio candidate

In **Motion → Set exact timing**, edit the selected outgoing segment’s hold,
duration and cubic easing together. Enter four space-separated control values
(x1 y1 x2 y2, each 0–1). A cut or final pose has no active curve editor.
An invalid edit cannot partially change the scene. A saved project or recovery
copy uses the same stored curve for preview and rendering; this adds no new
project format or video export permission. Native recovery, editor interaction
and production motion export evidence are distinct gates.


### Separate two-device still-preview editor (v8)

**Projects → Two-device projects** opens a separate library. Create a named
side-by-side stage, choose one image per labeled slot, switch the second device
model, and set either image to Contain or Cover. Reopen the same name to read
the saved screens and view the fixed-front Filament preview. The original
single-device project, selection, motion, and export flow do not change.

An image picker response belongs to its original slot and exact saved document;
a changed or deleted project rejects the result. The project store uses a
single serialized write lane and the existing v8 manifest/migration format.
Only the fixed-front still preview is exposed in this slice. It does not add
multi-device motion, arbitrary transforms, or Gallery/MP4 export.

### Physical motion proof is separate from the Stage preview

The two-device Stage previews still images only. A passing hosted emulator
cannot establish safe public MP4 on a physical device. Keep the public
control off. [Filament #10832](https://github.com/google/filament/pull/10832)
fixed an upstream native-window timestamp issue; it is not an APK-specific
hardware compatibility receipt.

For an authorized physical proof session, install the exact debug APK and
its matching instrumentation APK on an explicitly selected disposable
handset. Preserve both SHA-256s together with the build fingerprint and
Android version, omitting device serials from shared receipts. From the
debug app, run the test-owned
`NativeMotionCandidateTest#studioFullHdPortraitGalleryCancellationLeavesNoOutputAndFreshRetryKeepsExactMotion`
pipeline against the actual Gallery provider; obtain only the test-owned
`cache/studio-motion-full-hd-portrait/gallery.mp4` and `receipt.txt` via
`adb exec-out run-as com.androidmocks.app cat`. Independently decode them:

```sh
python3 -m scripts.video_studio_motion gallery.mp4 \
  --profile full-hd-portrait --gallery-receipt receipt.txt
```

That probe must validate 30/30 authored frames and exact timestamps,
nonzero pending bytes before cancel, zero visibility requests on cancel,
no pending row or scratch residue, and a fresh verified retry. Record the
codec that actually started and
[Android's classification for that codec](https://developer.android.com/reference/android/media/MediaCodecInfo#isHardwareAccelerated());
the advertised candidate logged before starting it is not enough. A
separate pre-existing, test-owned Gallery row must remain visible with
identical bytes through both cancellation and retry. None of a software
emulator codec, a codec-naming heuristic, hand-written test inputs, or this
checklist substitutes for that evidence.
