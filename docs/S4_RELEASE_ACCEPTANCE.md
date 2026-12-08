# S4 release candidate acceptance

This is a candidate gate, not a release certificate. Preserve the blocked S3 revision and the two-fix-up limit. Do not publish a test-signed artifact.

## Exact revision and build

- Require all existing fast workflows and native tests, including the API 26 and 36 Studio journeys, 200% font scale, marker CRC and resource stress tests.
- Build debug and minified/resource-shrunk release with strict lint for both. Retain R8 mapping and hash, original unsigned APK SHA-256, pinned Filament AAR digests and generated assets.
- Audit packaged release permissions and component export policy, require disabled backup and packaged backup resource references; retain actual manifest dump.
- On isolated CI emulators only, sign the exact unsigned APK using a disposable key, verify certificate and 16 KiB alignment, install cleanly and launch the normal Studio twice. Require viewport pixels, correct orientation and no crash evidence. Do not upload the test key or test-signed APK.
- A debug pass does not certify the minified release. No production signing key is configured or required by this workflow.

## Physical-device acceptance (not executed)

| Check | Required evidence |
| --- | --- |
| Install/launch | Actual signed candidate on a supported physical device; APK hash, build fingerprint, GPU, API level, clean and repeated launch |
| Import and persistence | Offline photo picker, EXIF orientation, bounded image decode, relaunch/rotation and process-death recovery |
| Output | PNG transparent edges and orientation, opaque JPEG, file picker cancellation and Gallery publication on API 29+ |
| Look development | Matched front/rear renders; glare Off/Subtle/Crisp with an unchanged imported screenshot; no false claim of transmission or exact palette color |
| Accessibility | 48dp controls, 200% font scale, real modal dismissal and preserved crop |
| Compatibility | Physical 16 KiB page-size execution where available, at least representative Adreno and Mali GPU evidence |
| Privacy | Airplane-mode workflow, private project deletion, no broad permissions or network |

Production signing, update-certificate continuity, store packaging and distribution authorization remain separate release-owner gates. Do not turn missing hardware or a failed emulator into a pass.

## Local host verification

At 12a47c5, the exact five Python files for release audit and artifact transfer were copied locally and checked using Git blob SHA-1 before executing the five unittest methods. All five passed (synthetic fixtures; permission declaration syntax additionally checked against the actual earlier fast-build log). No Gradle, R8, APK, Android SDK, emulator or physical execution occurred for this candidate. Full GLB validation also remains pending.

## Automated acceptance checkpoint — 031ed88

The prior host-only section is historical. Exact-source combined run [47648681088](https://github.com/smresponsibilities/androidmocks/actions/runs/47648681088) passed both API26/36 native jobs and the full release build. 90/90 Gradle tests, 104/104 Python tests, nine Khronos-validated GLBs, both strict lints and release security/alignment checks passed. Build archive 15987068242 and native archives 15988056036 / 15987024419 were downloaded and verified. Test-signed double-launch passed on both with expected pixels; no test key or signed artifact distribution. Physical checks above remain open. Visual review found partially clipped large-text controls; the next candidate reflows those controls and requires a fresh native gate.

## Wave 3 sideload preview

C1 tap-to-import is opt-in, persists locally, and tests projected rounded screen geometry plus tap time/slop cancellation. C2 accepts 1–10 selected images on API29+, prepares one image at a time, captures against the existing viewport, and publishes one output through the A1 journal before the next begins. The original project remains unchanged; cancellation stops additional items and already published items remain. The isolated emulator test uses two real MediaStore inputs, checks output pixel identity, no pending rows, and retained engine identity. A post-native-gate job produces a separate one-off signed R8 preview artifact and SHA256SUMS from the exact verified unsigned artifact. This is not the disposable native-test key/APK or a production/update-compatible signature; no key is uploaded. Full compile, lint, and native tests are pending. API26 continues using its original legacy gate.

Wave 3 follow-up restores direct aspect selection in the header without changing canvas allocation on mode changes. At 320dp the compact mode switch exposes the destination mode; at wider widths both modes have individual targets. The default Match preview remains unchanged. Corrects the consumer demo video export guard (built-in screen pixels are valid even when hasPhoto is false). These source changes are unverified until native gates pass.

Final candidate hardening: inspect coalesced MotionEvent history so out-and-back finger motion cannot qualify as a tap; reject stale picker results bound to a different project revision and wait at most five seconds for the original SurfaceView to be ready. Report actual completed/partial Gallery counts after batch termination. Native batch test also asserts eleven inputs are rejected before any capture. Isolated local Kotlin harness exercised 20 screen geometry and tap assertions against a reduced camera model; full Gradle/Android CI still required.

Run #65 API36 failure repair: compact mode destination is an actual button instead of an already-selected Tab, whose accessibility click can be suppressed. Restore the large-text action menu route to the export sheet. Batch publications use a per-operation UUID stem; the instrumented test queries pending/published rows with the API30+ Bundle contract and independently validates prefix, owner and path before cleanup. Cleanup never masks the primary assertion. This does not relax any test or grant media permissions. Native rerun required.

## Run 66 verified candidate

Run #66 https://github.com/smresponsibilities/androidmocks/actions/runs/48058099670, source cd8b5ce30ac4d870948906bf1046af45c41fd4c3, fast artifact 16166433677 (145 JVM tests, no failures/errors/skips; both lints clean), API26 artifact 16167673350 and API36 artifact 16167893555. Signed sideload artifact 16166234985 is one-off only. Two-image batch regression and recording 3/3 verified. Physical, ten-image stress, actual disk-full, negotiated HDR validation and FD adjudication remain open. See [post-wave audit](POST_WAVE_3_AUDIT.md).
