# Testing strategy

## Acceptance matrix

| ID | Scope | Required evidence |
| --- | --- | --- |
| T01 | Image import and UV | Labeled corner fixture, EXIF rotations, invalid media tests |
| T02 | Camera and lifecycle | Pure transform tests, 100 surface recreation cycles, physical orbit |
| T03 | Device asset import | Manifest/hash, GLB validation, malformed/oversized rejection, 3 views |
| T04 | Lighting and DOF | Focus-plane sharpness fixture, exposure and screen color chart |
| T05 | Image output | Exact sizes, transparency edge tests, preview geometry, cancellation |
| T06 | Video input | VFR, trim, rotation, corrupt input, decoded timestamp fixture |
| T07 | Video output | Frame count, PTS, EOS, codec failure, low storage and cancellation |
| T08 | Timeline | Endpoint, quaternion, seek, deterministic sampling tests |
| T09 | Motion | Recenter, orientation remap, sensor absent, reduced motion |
| T10 | Privacy | Airplane mode complete core flow, manifest audit, logs/URI review |
| T11 | Persistence/accessibility | Schema migration, process death, relink, TalkBack, 200% font |
| T12 | Distribution | License inventory, reproducible instructions, signed release and install smoke |

## Test layers

Pure JVM: reducer, geometry, device library metadata and screen-aspect validation, imported-device catalog limits, bounded GLB preflight and app-private device store round trips, export-frame bounds, background-palette ranges, deterministic camera timeline and video trim frame sampling, motion math, schema migration and portable-archive rejection. Instrumentation: shared image SEND/VIEW URI dispatch, managed media hashes, local revision recovery, missing media, newer-schema safety, sensor fallback/display-axis mapping, device switching, gradient-background and transparent-alpha rendering, lifecycle, surface and cancellation. Current store recreation tests model reopening from app-private data, plus instrumentation tests that recreate the activity and verify both a selected built-in device and a persisted imported device (validated against its manifest, rendered and removable) survive; they do not yet kill and restart the Android process. GPU golden: synthetic checkerboard and chart; compare masks and screen-region colors, not whole image byte equality. Start with p95 geometry error at most 1 output pixel for projected reference landmarks; color tolerance defined in shader document. Establish device-specific baselines after M0, never update blindly. Video inspection: decoded frames and container timestamps; compare expected burned-in frame IDs.

The Android workflow runs Gradle lint, JVM tests, manifest audit, hosted emulator smoke and debug APK artifact checks, and publishes workspace and pose-panel screenshots in the run summary; the documentation workflow runs separately. M3 instrumentation checks the rendered focus-plane guide, in/out-of-focus synthetic checkerboard, transparent PNG alpha, gradient background contrast and 24-patch screen color error while lighting/background change. Physical-device tests remain a distinct gate; hosted emulator success does not certify GPU compatibility, codec behavior, alpha fringes on vendor drivers or sustained performance. Record command, revision, fixtures, device, pass/fail and raw logs. No external personal media in CI. Release blocker: crash, data loss, privacy breach, incorrect export or missing rights.
