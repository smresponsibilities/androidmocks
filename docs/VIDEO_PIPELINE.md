# Video pipeline

Media3 Transformer supports trimming/transcoding and effects over Android codecs. It is a candidate for import normalization and audio operations; it is not automatically a deterministic 3D compositor. Use MediaExtractor/MediaCodec or Media3 adapters for the frame provider where explicit timestamp selection is necessary. Filament Stream/external textures are the first preview spike. See [technical sources](RESEARCH_SOURCES.md).

## Import and decode

Read dimensions, duration, rotation, color metadata and track availability before allocation. Preserve variable frame rate (VFR) timestamps. Trim start inclusive/end exclusive; seek to prior sync sample and decode forward. Resolve frameAt(t) to the most recent decoded sample not later than t (document gap policy). Respect crop and SurfaceTexture transform; never use a random current frame for export. Preview may drop frames; export may not silently do so. Handle EOS, seek flush, codec reconfiguration and cancellation. Copy imported media only when needed for durable project ownership, with user-visible storage cost.

## Synchronization

Use integer microseconds for source time, rational frame rate and explicit decoder acknowledgements; reject stale frames after seek using generation IDs. Bound decoder queues, wait for expected texture updates with timeout, and cleanly fail on deadlock. Audio muted by default for M4; later optional AAC track with trimmed alignment. HDR tone mapping is opt-in/explicit until validated.

## Acceptance

Use synthetic VFR clip with burned-in timestamps, rotated source, B-frames, corrupt input and short trim. Verify every rendered output sample corresponds to defined source frame selection, repeated export uses identical timeline decisions, no drift or leaked decoder surfaces. Test device codec variation; see [export](VIDEO_EXPORT.md).

## First recording ingress: use one preview as screen art

**Device → Frame from recording** uses Android's scoped video picker. It supports
a single unencrypted SDR H.264 or HEVC MP4 video track up to 60 seconds, 96 MiB,
and 4,194,304 coded pixels. The selected container is copied into an unlinked
application-private file descriptor, but audio tracks are not selected, decoded,
played or added to the project; cancel, completion,
or process death leaves no named recording behind. The app does not acquire a
persistent URI grant. Android's picker may itself offer a cloud media provider.
Cancelling a slow provider detaches that intent immediately. A bounded reader
pool allows one retry while the old provider is blocked; only an already
local, unlinked descriptor can enter the single decoder lane. Late results
are discarded and cannot replace the new recording.

An in-flight video selection can follow the same Studio project through
Activity recreation, without saving the video's URI or grant. Android may
return a pending picker result after a cold start; this is never authorized
by the saved request key, and Studio asks you to select the recording again.
Recreation after opening a review also asks you to reselect, rather than
holding a decoder or bitmap across Activity destruction.

The seek bar resolves a requested time against the last indexed presentation
timestamp at or before it, and frame buttons step through that index rather than
assuming constant FPS or decode order. The editing clock starts at zero even when
the platform reports an MP4 edit-list offset; decoder requests preserve Android's
source timestamp. A bounded Android buffer decoder accepts only a frame with
that exact presentation timestamp. It handles the frame crop, stride, and display
rotation while producing an SDR preview without obtaining a Surface.
The exact bitmap shown, not a second seek, becomes the project's ordinary screen
image only after confirmation.

### Inspect a trimmed range before choosing the still

Set **In** on the first frame to include and **Out** on the first frame to
exclude. Reset restores the original range. **Preview loop** decodes the 2–240
selected presentation samples (at most 4 seconds) in one pass; each preview is
bounded to a 384-pixel long edge and the cache adapts resolution so even a full
four seconds at 60fps fits within the same 27 MiB RGBA pixel budget. Only exact
indexed timestamps are accepted. Dense ranges have a bounded, cancellable
30-second wall limit; an idle codec that cannot make progress fails early.
Playback holds each frame until the next presentation timestamp (or the
valid container end for the last frame), wraps at Out and may skip a display
refresh without shifting the playback clock. **Inspect this
frame** exits playback and independently loads the chosen full-quality still.
Canceling or leaving the app invalidates the active loop; no partial or
superseded decode becomes visible. Loop bounds, frames, and original video are
not saved, and previewing alone never saves anything. No autoplay, video
export, or live scene recording texture is enabled by this workflow. The original recording is not a project
asset. Existing scene motion and still export are unchanged.

The original silent H.264 fixture has five color markers; the extended fixtures
cover a rotated, multi-GOP VFR clip and a full four seconds at 60fps. The
`generate_recording_fixture.py` and `generate_recording_extended_fixtures.py`
scripts independently verify exact timestamps, B-frames, rotation and marker
positions with FFmpeg. All three fixtures are instrumentation-only, never
included in the app package.

Pending output stays private while copied and independently read back at the
verified length and SHA-256. Cancellation can still roll it back before commit.
After requesting visibility, never delete or retry on a lost provider response:
confirm exact visible bytes instead, or report publication unconfirmed (not
"No file saved"). The disposable API 36 MediaStore probe uses the dormant app storage adapter
with the exact authored 720p retry. It checks partial-write and pending-cancel
rollback and an unconfirmed visibility reply. Video mutations target the
inserted URI and require its unique filename and pending state in the provider
selection, not just in a prior query. The native gate forces a synthetic row
visible in the rollback check/delete gap and requires that its bytes survive.
No unfiltered retry is allowed after a mismatch. Only test-owned synthetic
rows are cleaned up. This does not certify OEM Gallery/Files or expose a
shipping MP4 export command. Still export's
Files safety gate refuses existing files and uncertain non-regular destinations and never
deletes a picker-selected URI, even if write acknowledgement is lost. SAF does not have
MediaStore's pending visibility or owned rollback. A future MP4 Files route must verify
that destination's exact bytes and distinguish incomplete or ambiguous outputs without
assuming ownership; it cannot reuse the pending Gallery adapter. The Files descriptor
gate exercises Android's scoped Downloads provider and seeks a real DocumentsUI grant
on the API 36 runner; it does not cover the Compose export button, all OEM or cloud pickers.


The dormant app encoder holds a single process slot from setup through native
release. Filament detaches on its render owner while drain is still available;
the serial drain worker then retires the muxer, codec and input surface in
order. A short timeout or owner interruption fails the export and leaves
release queued. A second attempt cannot acquire the slot until cleanup succeeds;
unconfirmed native release quarantines the slot for this process. The private
muxer takes an already-open file descriptor, so late drain cannot recreate the
staging filename. The API 36 Studio gate forces an intentional wait after real
samples, requires failure and no published output, then releases the wait and
requires a clean exact retry. This is not evidence of recovering an indefinitely
hung device driver. Sources: [MediaCodec release](https://developer.android.com/reference/android/media/MediaCodec#release()),
[MediaMuxer descriptor ownership](https://developer.android.com/reference/android/media/MediaMuxer#MediaMuxer(java.io.FileDescriptor,%20int)).


Screenshot import and exact-original relink also separate provider work from
result delivery. An unresponsive or cancelled provider retains one of two
admission slots until its real descriptor work finishes. A bounded dispatch
buffer lets the next request enter while a finished reader delivers its result;
the app still refuses a third active read and removes requests cancelled before
dispatch. The Android relink gate holds both physical threads in these different
states, then proves that the exact replacement succeeds while the first
cancelled provider is still blocked. No original/project revision is changed
by a misleading busy result or by cancellation.


Dormant app video jobs also bind to one live editor and one immutable project
document (scene, media identity and fit). Pixels come from the pinned,
hash-verified local original, never from the live preview or a picker URI.
Starting also requires a resumed Activity, input focus for its own window,
and the top-resumed role on [multi-resume Android](https://developer.android.com/develop/ui/views/layout/support-multi-window-mode#multi-resume).
Project changes, pause, losing window focus, or losing the top-resumed role
revoke the ticket. Returning to the same pane does not resume a cancelled job.
Immediately before publishing, the job claims one irreversible authorization
under the same lock used to revoke it. A revocation that wins removes only
this job's pending row. After the claim, the provider's visibility request
cannot safely be undone. The hosted guest exercises a project switch and a
real focusable window taking input from still-resumed Studio while Gallery
holds pending MP4 bytes. This dialog test is not physical split-screen proof.
The recording-picker result separately uses a test-owned receipt rather than
a volatile log tail. Public MP4 remains disabled.
