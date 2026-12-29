# Image export

Freeze scene and requested dimensions. Render offscreen using the same camera/material pipeline; asynchronous readback with explicit stride, orientation and color format. PNG supports transparent background; JPEG requires explicit opaque background and quality. The original GLES prototype exposed an opaque/transparent PNG choice: transparent output clears the background to alpha zero and excludes the preview-only focus-plane guide; opaque output uses the selected background preset. Offer aspect presets 1:1, 4:5, 3:4, 9:16, 16:9 and custom bounded dimensions. Start at 1080p-class sizes, query maximum texture/target sizes and estimated memory before 2K/4K or larger. No guaranteed 3x export until tested.

## Output transaction

Render → encode to private temporary file → validate dimensions/format → publish using MediaStore pending item on supported API or user-selected document URI → clear pending only on success. On older API use appropriate document picker fallback. Delete partial output on cancellation/failure when possible, disclose cleanup failures. Do not retain unnecessary EXIF or source path. For transparent PNG use correct straight-alpha encoding and test against contrasting backgrounds.

## Acceptance

Exact dimensions, correct corners/rotation, no unexpected padding, readable device screen, transparency checkerboard and no alpha fringe. Simulated low storage and cancellation leave no visible partial output. Match preview geometry on all supported aspect ratios. Repeated exports release readback buffers.

## Share an image without saving a Gallery copy

From Export, choose **Share image** after setting framing, format and
transparency. The same renderer freezes the scene and current motion frame; its
PNG or JPEG opens the Android Sharesheet. Nothing is sent until the user picks
a destination. This path does not write a Gallery entry or share source photos,
project documents, or MP4.

A complete encoded image is atomically moved into one private Android cache
subdirectory. The [Android FileProvider](https://developer.android.com/reference/androidx/core/content/FileProvider)
is not exported and offers a single temporary, read-only URI to the chooser.
The app will not grant write, persistable, or whole-directory access. New reads
expire after 15 minutes; already opened files or copies made by the recipient
cannot be recalled. Expired copies are pruned on startup and before the next
share, and while the app process remains active. The cache is limited to eight
files and 64 MiB, with at most 20 MiB per image; an active copy is not displaced
to make space. Save remains available when the sharing cache is full.

Unit coverage checks the staging boundary, quota, expiry and retained hand-off.
The Android provider test independently checks both formats, the chooser's URI
and flags, read-only enforcement and out-of-scope paths without a GPU.

## Still export preflight

The export sheet uses the same preflight as the save action. Instead of
silently doing nothing, it explains a missing image, unfinished image
preparation, active camera movement, or unavailable preview. **Go to Device**
opens the relevant recovery controls for unavailable screen art. Opening the
sheet pauses motion at the visible frame. Render and
publish gates remain separate: enabled does not claim a frame was read, and
native readback still checks the live surface and screen preparation. If Android
recreates Studio while you are reviewing a motion frame, the same project and
revision reopen at that exact frame, paused. The preview in/out range also
survives. A different project, a missing source, backup recovery, or a fresh
app process starts from the saved scene instead; the preview never rewrites
the authored camera or resumes playback automatically.

Match Preview displays dimensions from the renderer's current surface pixels,
not the screen aspect or Compose layout. Fixed frames show their exact recipe
dimensions. The current surface is cleared when it disappears; no stale size
is guessed. This changes neither the offscreen projection nor the native
renderer/export format.

## Still publication receipts

PNG and JPEG use the same bounded byte-for-byte write verification, including
end of stream. **Image saved** requires a matching
readback. Gallery rows stay [pending and owner-only](https://developer.android.com/reference/android/provider/MediaStore.MediaColumns#IS_PENDING)
until the first check passes. After asking the provider to publish, Studio
checks the exact row is visible and still contains the same bytes. A failure
before publication can roll back only that still-pending item. Once visibility
was requested, no image is automatically deleted or saved again. If confirmation
is unavailable, check the AndroidMocks album before retrying.

After a confirmed Gallery save, **Review saved image** opens a downsampled preview
inside Studio with the original dimensions. It reads only that exact row, verifies
the bytes again, and decodes that snapshot. A changed, moved, deleted or inaccessible
row shows a failure instead of substituting another photo. Closing review does not
block another export or change the project. The receipt ends with a new export,
project switch or process exit; no Gallery item is opened or shared automatically.

Play/Pause stays beside the time so a reviewed pose does not push the primary
playback control below the compact dock. The compact Android acceptance test
uses real screen touches on freshly
identified, enabled and labelled controls in the foreground Studio window.
Each touch target must be at least 48 dp and expose its accessibility action.
It tests the saved Gallery image against the selected render and checks that
reviewing it leaves the source scene and saved bytes unchanged. The screenshot
and labelled-target diagnostics are evidence on failure, never alternate
pass conditions.

Files uses the user-authorized [Create Document](https://developer.android.com/training/data-storage/shared/documents-files#create-file)
result and explicit truncating write mode. Some providers grant only a write
or return a readability stream without stable file size. In that case Studio
can report a completed write, but does not mark it verified or delete a file
merely because readback was unavailable. This does not promise a wall-clock
bound for a provider call or crash recovery after the OS kills publication.
Share uses a separate private, expiring file; it is unchanged.

## Read-only share lifetime

Opening the Sharesheet requires the operation's own private prepared copy to
still exist at its expected size. A current session timestamp alone does not
survive cache eviction or a truncated file; Studio offers Save instead. The
[FileProvider](https://developer.android.com/reference/androidx/core/content/FileProvider)
uses the same live-file and expiry checks for opens, MIME type, and the
[standard name/size columns](https://developer.android.com/reference/android/provider/OpenableColumns).
Expired or absent copies return no metadata; there is still no write or delete
permission for recipients. This does not revoke bytes already read by another
app. Share file names, staging, TTL and quotas are unchanged.

## Cancel preparation before handing off a still

Use **Cancel export** while Studio captures or encodes a still. Dismissing
[the Export sheet](https://developer.android.com/develop/ui/compose/components/bottom-sheets)
while still preparing also requests cancellation. The current callback is
allowed to drain safely, but cannot start a destination. A ready private share
copy is discarded; no chooser is launched and no Gallery row is inserted. A
replacement export cannot take a cancelled job's slot before it drains.

Gallery hands off encoded bytes only from the resumed Studio owner. Use
**Cancel export** until Gallery starts making the verified image visible.
A provider call that is already running may still need to return; Studio
keeps the export busy until it can prove that its own pending item is gone.
If cleanup cannot be confirmed, it says so instead of claiming that
nothing was saved. Once publication starts, cancellation cannot remove
the item. A retry starts a fresh export and never reuses the old pending row.

Once the external Files picker opens, use its own Cancel action. Studio
does not undo the Sharesheet or interrupt an external provider write. No temporary source media,
URI grant or in-flight action is added to saved projects. The export-state
regressions check all three destinations and stale callbacks; native control
timing and provider UI remain device acceptance gates.

The current Studio candidate uses its own Filament offscreen still path; see the [Studio shipping plan](STUDIO_SHIPPING_PLAN.md).
