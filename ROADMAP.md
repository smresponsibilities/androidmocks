# Roadmap

**No release yet.** The verified `main` baseline (`4daa8a4`) contains research and
documentation, not an Android package. The active implementation is [Studio PR #8](https://github.com/smresponsibilities/androidmocks/pull/8).
An assembled APK or emulator smoke test is not a supported-device certificate.

| Milestone | Studio candidate | Next acceptance gate |
| --- | --- | --- |
| M0 / v0.0 · Foundation | Technical plan, fixtures and local validation | Keep exact reproducible package and receipts separate from supported-device evidence |
| M1 / v0.1 · Scene → still | Photo and camera controls, PNG/JPEG to Files, Gallery and Sharesheet | Actual picker → labeled screen → exact viewport/export framing and alpha; inspect OEM Files/Gallery writes and lifecycle |
| M2 / v0.2 · Device library | Original generic phone, tablet and slab | Validate screen mapping and original GLB evidence on supported Android GPUs; newer devices and custom assets stay gated |
| M3 / v0.3 · Studio look | Camera, lighting, background and still options | Check optical framing, color and transparency on hardware; not a guarantee of PoseKit-equivalent effects |
| M4 / v0.4 · Recording & MP4 | Bounded VFR frame review, trim and selected still; prior API 26 decoder evidence and API 36 test-only encoder. **MP4 is disabled.** | Measure compact import/recovery and exact app-to-Gallery rendering, then prove continuous moving texture, accessible export/cancel UI and supported hardware |
| M5 / v0.5 · Motion & projects | Editable keyframes, review/trim/still at exact pose, camera-only reuse, private recovery/relink and clip variants | Exercise Studio controls on Android; confirm independent destination image, look and selection. Portable archives, multi-device and sensor authoring stay separate |
| M6 / v1.0 · Release | No certified hardware matrix, signed distribution or store listing | Physical Adreno + Mali and 16 KiB runtime, accessibility, OEM storage, resource/thermal budget and offline privacy; then a separately approved release |

## Native stop line

The Studio branch push reuses its successful exact-head build artifact on a
GitHub-hosted Ubuntu API 36 KVM guest. The focused run checks the installed
Studio viewport, still destinations, project/recovery, calibrated recording
fixtures, and separate 320px and 720p codec diagnostics with independent
decoded marker and exact container-clock evidence. The 720p test must stop
after real encoded output, remove its partial file, and complete a fresh
30-frame retry. A separate test-only Studio route renders an authored scene, then
checks the exact authorized source through the app-owned Gallery route. The
candidate gate separately decodes the actual Gallery readback, requires a project
switch with pending bytes to remove only its own row without asking for visibility,
and retains the partial-write, explicit cancel and lost-acknowledgement controls.
If Gallery cannot confirm an image save after the visibility request, Studio
can recheck that same row and the attempted byte digest, without writing or
deleting anything. Saving another copy requires a separate confirmation.
The check is scoped to the current project; it is not a scan of the album.
An encoded still retained across Activity recreation waits for its original
scene, revision, and screen-image identity to reopen before Gallery, Files,
or a Sharesheet can start. If Files returns a destination before loading
finishes, its one scoped result stays in memory until the exact source
matches. Reopening an edited scene under the same project name retires the
old output, including any unshared private copy. A different or missing
project cannot publish it, and process death never keeps that
pending destination or its encoded bytes. In Android 10+ split-screen,
direct Share also requires the top-resumed Studio at the handoff. Losing
that status revokes an unfinished Share; returning to the pane requires a new
tap. Entering or leaving split-screen retires an unfinished Share from the
previous window mode, including a result retained by Android recreation. Android 8 and 9 revoke on split-pane pause instead. An actual background
stop revokes unfinished Share even if Studio is later recreated while
backgrounded. Immediate configuration recreation still waits for the exact
source project instead of replaying into a different one.
If an autosave fails during rotation, Studio can continue showing the exact
pending edit in the same task while the process is still alive. The warning
and Retry stay visible; the previous durable manifest is not displayed as
that edit or rewritten in the background. Export waits until the recovered
edit saves, and no staged output is replayed. If Retry cannot write the original,
Save recovery copy saves the exact in-memory scene under a new name without
changing the original or its backup. **Open saved copy** verifies that the
named copy still has the exact saved scene and screen before switching. A full
recovery copy can be opened while the original still cannot save; the original
and its pending edit are left alone. If the dialog is closed, **Review saved
copy** returns to the same receipt while that exact edit is still open. Rotation
can keep it only if Android recreates the exact unsaved editor in the same task.
That also covers a confirmed full copy still writing when the screen rotates:
its receipt is offered only after the exact fork succeeds, never auto-opened.
The receipt is never written to disk or restored to another project or process. A layout-only copy never bypasses a
blocked source save if that would drop its image. When autosave cannot write,
Studio also tries to keep a bounded private recovery record. After process restart, an unchanged primary can offer an explicit copy
of that edit; it never replays it into the original. An already promoted
private screenshot can also survive an interrupted save. The recovery record
protects those exact local bytes from cleanup; no photo picker or provider
grant is needed. Saving a layout-only copy does not discard the image recovery.
If that exact image is later missing or damaged, an intact recovery record
can still offer **Make layout copy**. That explicit action salvages the
authored scene and motion, never substitutes another image, and leaves the
original untouched. A damaged or obsolete recovery record itself is ignored.
The isolated API 36 restart gate exercises both copies through the same
**Export → Save to Gallery → Review** route and checks the stored PNG against
the recovered camera, expected screen, and exact primary-volume destination.
Cancelling the recovered scene’s second export must add no Gallery row; an
explicit retry gets its own row without altering the first published PNG. This
does not certify Gallery on Oreo or any physical device.
Project and range-copy dialogs keep Save, Cancel, and Open saved copy out
of the scrolling form and above the onscreen keyboard. The keyboard’s
Done action only closes the keyboard; it never creates or opens a project.
If the 3D renderer exhausts its redraw attempts and shuts down cleanly,
Studio offers **Retry 3D preview** on the same live surface. It retains
the exact paused pose and owned screen, never reopens the project or picker,
and blocks export until a fresh frame. A failed native teardown cannot retry.
The minimum-SDK suite
checks the native chooser boundary; the API 36 suite also requires genuine
multi-resume in two nonoverlapping Android tasks, focus transfer by touch,
private-copy cleanup, no replay on refocus and exact bytes on a fresh Share.
It uses Android's public launch-adjacent Intent in a debug build, not a
simulated lifecycle callback or an outbound share.
The app privately checkpoints one exact pending Gallery row and byte digest
per project, before requesting visibility. It keeps at most eight recent
projects; each check expires after 24 hours. Saving another project never
replaces this project's hint (unless it falls outside that bounded history).
Studio still offers only an explicit read-only check of the open project's exact
row, even if a process restart lost the save result. Cancelling a second save before visibility
preserves the earlier installed recovery hint; a known unpublished retry
does not retire it. A cancelled copy also offers **Check previous Gallery save**
in the same Studio. Trying Files or direct Share keeps that exact Gallery
identity separate; it requires a fresh, explicit read before it can be
shared again. No image cache, provider visibility guarantee, automatic
share, retry or deletion is implied.
The fault test reinstantiates the checkpoint reader after a lost visibility
reply; the separate force-stop gate relaunches two synthetic projects, checks
each project's distinct image, and verifies that neither check creates a duplicate.
The API 36 cancellation and retry case preserves only its five tiny synthetic
PNG samples after exact-row cleanup. The host hashes the first image before
and after retry, compares the retry to its distinct expected pixels, and
requires the completed persistence suite. No user image or MediaStore URI
is placed in an artifact. These checks use disposable API 36 rows and no
path exposes user MP4 export.
A fresh Studio task can restore the last paused review from a tiny private
bookmark only when the committed scene and original media still match. The
Library opens in edit mode; playback and export never restart from a bookmark.
The on-disk bookmark leaves the project revision and export recipe unchanged.
Selecting a distinct authored camera moves both the rendered camera and its
timing row in one Undo/Redo step. Moving between identical cameras changes the
selected timing row without creating a camera edit. The Studio guest tests
read actual transparent stills before and after both history actions and
verify that the next duration change only edits the restored row.
Timeline authoring controls are tied to the project revision and selected row
they displayed. A delayed tap or drag cannot retime, replace, or delete a
different row after a project change, selection, or Undo. A queued insertion
also cannot move to a later preview frame. A fresh edit of the restored row
is saved normally.
An appearance change made while reviewing Motion keeps the exact paused pose
in the viewport and the still, including Studio Looks and Undo/Redo. The
edit camera and authored keys stay unchanged; explicitly choosing a camera
or changing the timeline exits review instead. Selecting an opaque backdrop
changes its color and output transparency together: one Undo restores both
and leaves the same reviewed pose ready to export.
Trimming a reviewed range keeps an in-range paused camera at the equivalent
clip time. Undo restores the old in/out points, playhead, and timing row;
Redo returns to the same trimmed clip without starting playback. Compact Motion
keeps Range, Trim range and Save copy above the inspector scroll when the dock
has enough room. Short split panes keep all controls scrollable. Trim and copy
require separate confirmations. A trimmed playhead outside the range enters
at the in-point; a separate copy always opens statically at its own in-point.
The source project is not changed. Undo and Redo keep the same history across
rotation and immediate Activity recreation in one task, after the exact
document and screen reopen. This includes the old timeline, in/out points,
paused playhead and pose selection. Opening a different source, recovering a
backup, or starting a fresh task does not inherit that history. History is
not serialized to disk.
Removing an available screen image offers an explicit Undo in the same Studio
session. A private lease keeps only that exact original recoverable, including
after other scene edits or rotation in the same task. A recreated Studio must
reopen the exact edited document before offering Undo. A replacement, different
source, or closed task releases the lease. Recovery reads local bytes without
revisiting the photo provider; process death does not retain image Undo.
New screenshot imports reject animated PNG and WebP consistently instead of
letting a platform decoder silently choose a fallback frame. Studio leaves the
previous screen and its authored motion in place, and offers the recording-frame
route separately for video. Existing saved image identities are not rewritten.
If preparing a screen texture fails, Studio clears the previous texture and
blocks still export. Retry screen preview uses the already-owned original;
it does not request another provider grant or replace the project's image.
Screenshot and original-image providers read into bounded private staging
without holding the project-save lane. Cancelling a queued read leaves existing
edits untouched even if the external provider is unresponsive.
The standard API 26/36 guests remain distinct from the separately labeled
API 36 16 KiB x86_64 guest. On pushes that change app/runtime inputs or the
emulator gate, and on the full release workflow, the 16 KiB guest uses a
separate system image and verifies `getconf PAGE_SIZE=16384` and both
backcompat switches off before installing the checksummed APKs. A standard
4 KiB guest, an alignment-only scan, or a missing compatibility receipt
cannot satisfy it. This [Android-supported userspace
check](https://developer.android.com/guide/practices/page-sizes#test) is not
physical ARM64/OEM or GPU proof.

The first [16 KiB run](https://github.com/smresponsibilities/androidmocks/actions/runs/52016980317)
verified page size with both fallbacks off and loaded the packaged Filament
libraries. The picker, Files, isolated codec and authored motion tests
passed. It did not pass the full suite: Android's low-memory killer sent
SIGKILL to foreground instrumentation twice in the default 2,560 MiB
guest. The 16 KiB lane now allocates 4 GiB and checks guest `MemTotal`
before installing; it does not change page-size checks or skip tests.
The next [exact run](https://github.com/smresponsibilities/androidmocks/actions/runs/52018663655)
passed all 43 tests in each API 36 guest, including the 4 GiB 16 KiB
profile with both compatibility fallbacks disabled.

The app declares API 26 as its minimum. Compatibility-changing pushes also use the
same checksummed APKs on that API, covering the 10 Studio renderer/editor
journeys, 17 supported persistence/recording/share checks and a real
DocumentsUI cancel/scoped-save round trip. The test requires the exact granted
document, byte-for-byte output, refusal to overwrite and synthetic cleanup.
[Oreo DocumentsUI](https://android.googlesource.com/platform/packages/apps/DocumentsUI/+/refs/heads/oreo-release/res/layout/fragment_save.xml)
and current AOSP declare the same filename and Save resource IDs. One later
API 26 guest booted but timed out before the app APK installed; there was no
Studio instrumentation result from that attempt. The Oreo guest uses
[ADB push-install](https://android.googlesource.com/platform/packages/modules/adb/+/refs/tags/android-16.0.0_r4/docs/user/adb.1.md)
with a separate bounded install budget and explicit package readback. This
does not relax a Studio assertion or treat a timeout as a retry or success.
API 29
MediaStore Gallery/Downloads and the API 36 recording-picker and MP4
instrumentation are not substituted for API 26 features. The full release
script checks the exact current Studio method list instead of a stale
seven-test success banner; it still runs the full legacy stress controls.
KVM accelerates the guest CPU, not the software ANGLE GPU. The isolated probe
does not prove the app-owned compositor or storage, which have separate
test-only routes. Strict lint still gates these artifacts. Only routine upgrade hints for the exact
checksum-checked Gradle and Filament pins are excluded; compatibility and
dependency risk findings still fail the build.

Start with one synthetic short 720p H.264/30 fps run on a supported Android lane.
Record device/API, renderer/backend, encoder and candidate SHA. Match unique
decoded pixel markers and presentation timestamps to the exact integer timeline;
test VFR, skip/backpressure, cancel while preparing and encoding, output rollback,
file/row cleanup and resource release. A second run with bounded stalls must not
change sample identities or PTS. Only then test 1080p30 and scoped user export.
Do not enable MP4 from host FFmpeg, an advertised codec profile, an isolated
decoder, or APK compilation.

The gated full-HD portrait probe adds a separate 1080×1920, 30 fps app-to-Gallery
case. It must cancel with real pending bytes, remove only that row before any
visibility request, and verify a fresh retry from the same saved Studio scene.
Its decoded clip must prove portrait pixels, 30 distinct poses and exact PTS
without rotation metadata or a lower encoded resolution. Two API 36 runs
([portrait](https://github.com/smresponsibilities/androidmocks/actions/runs/52003098517),
[foreground rollback](https://github.com/smresponsibilities/androidmocks/actions/runs/52004606819))
passed the app-side portrait cancellation and retry. Their independent
pixel check was red at 270×480: the closest poses were distinct, but area
averaging reduced their detected difference to 15 pixels. Replaying both
archived 1080×1920 Gallery files at 360×640 resolves 30 masks with a
121-pixel minimum difference. The portrait oracle now requires at least
64 pixels at this scale, strictly more per sampled area than before; the
720p oracle and exact timestamp/cancel gates are unchanged. This is still
guest evidence, not a public or physical-device approval.

Use the hosted KVM guest for picker, Studio and encoder checks. The local
non-KVM guest failed in the encoder and an isolated EGL control; do not repeat
it unchanged. Guest results do not substitute for release hardware.

## Scope order

Prioritize one device, private original assets, stills, and SDR H.264 before
more formats or devices. 60 fps, 2K/4K, alpha video, HDR, branded models and
batch export need separate capability/right-to-use evidence. Use the
[capability comparison](docs/FEATURE_PARITY.md), [ticket ledger](docs/MASTER_ROADMAP.md),
[acceptance tests](docs/TESTING_STRATEGY.md) and [performance budget](docs/PERFORMANCE_BUDGET.md).
