# S2 durable projects and media — candidate

Baseline: f1f53ec8c471414407044f9aa3c33deed097e9ba. All five fast workflows and both native API26/API36 jobs passed in run [47579144953](https://github.com/smresponsibilities/androidmocks/actions/runs/47579144953). Actual front, hero and rear captures inspected from artifacts 15958040941 and 15958200330. Both rear renders are too dark; refine back lighting during S4. These are emulators, not physical GPU signoff.

S2 uses an application-scoped single I/O lane, private content-addressed media with full SHA-256 verification and bounded import, immutable schema-v1 project snapshots, atomic manifest replacement with independent backup, per-project debounce and monotonic revisions, and pinned in-flight imports. GC is conservative and not automatically destructive at startup. Unsupported/corrupt projects fail closed. Active-project selection file is only a pointer, never an authoritative media index. Basic create/open/delete controls; switching drains old project writes before loading a new one. No project name beyond the validated ID. The still export holder survives Activity configuration changes for encoded PNG, SAF picker state and writes; native readback itself is cancelled on destruction. Pending export bytes are not persisted through process death. No new dependencies.

Local results: 32 actual filesystem assertions, 23 document model assertions, 20 save queue assertions, 20 export state assertions = 95. Android adapter and Compose holder type-checked against minimal local API stubs only. Actual Activity compilation, native JSON/lifecycle test, project browser interactions, process-death and device filesystem guarantees not yet certified. Existing Studio integration suite includes durable synthetic image import, flush, Activity recreation, restored document and exact image colors. No extra emulator suite. A write queued but not completed when the process is killed can still be lost; no lifecycle callback promises disk durability. Retain old source on failed save and surface retry. Still readback timeout/framing correction remains S3. Rollback: revert code candidate; private project/media files are not deleted by rollback.

## S2 fix-up 1

Fast build [47580503946](https://github.com/smresponsibilities/androidmocks/actions/runs/47580503946) failed at ProjectDocument.kt:30 because the public nullable motion property is declared in a separate Kotlin module and cannot be smart-cast. The original local same-module harness did not reproduce this compiler boundary. Use a safe-call chain and preserve the keyframe bound. No behavior change, test weakening or dependency addition. Four other fast checks passed; Android build and runtime verification remain pending. One of two allowed S2 fix-ups used.

## S2 fix-up 2

Fast build [47580778241](https://github.com/smresponsibilities/androidmocks/actions/runs/47580778241) passed compilation, JVM tests and APK alignment but failed strict lint with three errors: StaticFieldLeak in ProjectStore.kt:24, UnusedResources for studio_title, and UseKtx in ProjectStore.kt:73. Move the store to StudioApplication ownership, remove the unused resource, and replace the unreleased selection preference with a bounded validated atomic private file using the existing storage writer. Retain explicit failure propagation rather than discarding the preference commit result. Add a JVM test covering fresh selection, reopening, replacement, invalid IDs and corrupted pointer. No dependencies, lint suppressions or test weakening. Two of two permitted fix-up commits used; if this candidate fails, report the exact failing log before further changes. Native verification remains pending.

## S2 final emulator gate

Commit 29b4dd1 passed all five fast workflows and both native API26/API36 jobs in [47581810479](https://github.com/smresponsibilities/androidmocks/actions/runs/47581810479). Both logs show boundedPhotoDecodeFitAndLiveReplacement and OK (7 tests) for Studio, independent marker CRC passed and smoke exit 0. The implemented JSON, actual image import and Activity recreation regression passed. This does not establish abrupt process death or physical storage durability. S3 uses a strict v2 manifest migration for finish state; retain v1-compatible project bytes before downgrading an APK.

## Duplicate a project without changing the original

In **Projects**, enter a new project ID and choose **Copy setup only** or
**Copy with screen image**. The first option retains the device, scene, camera
poses, and motion, but does not read or copy the screen image. It can recover a
reusable setup even when the original image was lost. A full copy keeps the
same verified private image identity; it does not write another copy of the
bitmap. Missing or corrupt image bytes stop that copy before publication.

The new project starts at revision zero and appears in the project list. The
original stays open and is never rewritten by the copy. No blank, corrupt, or
future-format destination is overwritten. Image retention follows all
committed projects that reference it. There is no schema migration, playback
restart, gallery write, or cloud permission.

## Library recovery and explicit project creation (B13-T01/T02)

Selecting a project from the library opens the existing manifest only. A stale
row is removed if the project is already gone; the editor keeps its current
project, and no blank replacement is written. Delayed autosaves also refuse
to recreate a deleted project. Explicit Create remains an
atomic, collision-rejecting operation. The last-selection pointer selects no
fallback project when it is invalid or points to a removed project. Only a
fresh, empty library is bootstrapped with the default; an already-written sole
default can be reopened uninterrupted if the first selection write did not
finish. Other unselected libraries let the user choose a project explicitly.

Missing projects, unreadable revisions, and files from a newer schema have
separate notices. If a valid previous revision can be read, the existing
recovery warning applies and that read does not repair or overwrite either
manifest. An existing project can still be switched to from cold-start
recovery, and pending edits to the current project are flushed on the same
serialized lane. No format, app permissions or media behavior changes.

The host regression runs the actual project-open and save-queue code against
real temporary files with a test document codec. It does not certify the native
Studio UI or emulate the Android JSON runtime.

## Restore the original screen image (B13-T02)

If a project opens without its screen image, use **Device → Restore original
image** and choose the same source file. Android's [scoped photo picker](https://developer.android.com/training/data-storage/shared/photo-picker)
provides only that file. The Activity binds the choice to the current project
and its expected image; a result with no matching pending request is ignored.
If Studio is recreated while choosing, reopen the action to try again. To
change the artwork intentionally, use **Replace photo** instead.

A restore must match the saved byte count and SHA-256 before decoding. The
image format and bounded decoded dimensions must also match before the private
blob is published. A missing blob can be recreated; an existing corrupt regular
file can be atomically replaced by its verified original. Non-regular objects,
substitutes, decode errors and changed temporary files are refused without a new
blob. The current and backup manifests, crop, scene, undo history and selection
are not rewritten by the restore. No provider path or URI grant is persisted.

Filesystem tests cover restored and absent bytes, rejected substitutes and
non-regular paths, unchanged shared project manifests, and staging cleanup. The
Android decode test uses an original tiny synthetic fixture; building it does
not establish that the picker or device-rendered preview ran.

### Keep editing a scene while its screen image is unavailable

Scene, camera, motion timing, screen fit and still-output edits can be saved
in the original project even if its screen image went missing or its regular
blob was damaged. Switching projects and reopening keeps those edits and the
exact saved image identity, so the picker can still restore the original.
Export remains blocked until the image is restored, replaced or cleared.

Only autosave of an existing manifest may retain the unchanged descriptor
(hash, format, decoded dimensions and byte count). Creating a project,
copying with the image, claiming different missing media, or hitting a
non-regular path stays fail-closed. The existing atomic primary/backup
transaction and future-schema protections are unchanged. Use of
[app-private files](https://developer.android.com/training/data-storage/app-specific)
and [`NOFOLLOW_LINKS`](https://developer.android.com/reference/java/nio/file/LinkOption)
does not introduce new storage permissions or provider grants. JVM tests
exercise real temporary files and the ProjectStore queue; the Android JSON
and Bitmap recovery case also compiles into the test APK but that does not
establish that it ran on a device.


### Save the first edit after opening a recovered revision

When an unreadable primary falls back to a valid backup, reopening Studio
keeps the recovered scene but does not rewrite either manifest. Previously the
same running save queue could remember a higher revision and reject the first
new camera, timing or artwork edit as stale. Now a real edit advances beyond
both the recovered revision and the last revision committed by that running
queue. Before the first edit, opening, backgrounding, and closing the recovered project do not repair the manifest.

The serialized I/O lane issues one in-memory writer per successfully opened
project. Reopening that project or deleting it retires the previous writer;
delayed callbacks cannot override the new session even with a larger revision.
Pending writes still drain before a successful open, rejected image pins are
released, and the existing atomic backup transaction remains unchanged.
[Android's atomic-file guidance](https://developer.android.com/reference/android/util/AtomicFile)
likewise separates atomic replacement from concurrent access; the Studio lane
continues to own ordering. The edit session is neither an Activity saved-state
payload nor a project schema change. Real temporary-file regressions exercise
recovery, stale writes, ID reuse, manifest preservation and revision bounds.

### Review and remove only unused Studio copies

**Projects → Review unused images** starts a read-only scan of the app's
[private project storage](https://developer.android.com/training/data-storage/app-specific).
Studio shows a count and logical file size. Nothing is removed until the user
confirms the specific preview. The serialized writer rescans before removal;
new candidates, changed files, newly pinned imports, and files now referenced
by a current project or its backup stay untouched. New copies are protected
by the existing 15-minute grace period.

An unreadable or unsupported manifest, a redirected directory, or an unexpected
object in the media namespace blocks removal entirely. The original system photos, Gallery and
Files exports, project manifests, and pending import staging are outside
this operation. The result reports successfully removed private copies, not
a promise about device free space or secure erasure. No background cleanup
or new permissions are introduced. Host tests use isolated temporary files
and exercise review/confirm races, references, pins, and refusal paths.
