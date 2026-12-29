# Video export

Baseline: SDR H.264 MP4 at 1080p30 if codec reports and actually supports selected size/rate. Use MediaCodec surface input and MediaMuxer (or proven equivalent). Query encoder color format, alignment, bitrate range, size/rate and capabilities; configuration can still fail, so handle errors and present a lower-quality choice, never silently downgrade. 2K/4K, 60 fps, HEVC and alpha are experimental. Standard Android H.264 MP4 is opaque; no promise of iOS HEVC-alpha compatibility.

## Deterministic export algorithm

For frame n at rational fps f, evaluate scene at `floor(n * 1000000 / f)` microseconds (rational arithmetic for noninteger rates). Count frames with timestamps before requested duration. Acquire expected decoded frame, render to encoder surface through validated timestamp bridge, submit presentation timestamp, drain codec concurrently, write muxer samples only after output format is available. Handle codec config buffers, EOS and monotonic presentation times; verify stream with decoder and metadata. A Filament surface swapchain alone is not proof of PTS control: M0 must prove bridge, or choose alternative adapter. A bounded CPU readback fallback may be diagnostic, not advertised as performant.

## Job handling

Job captures scene, source hashes, resolution, fps, codec, color and duration; use bounded queues, foreground user-visible progress if required, storage check, thermal warnings and cancellation. Do not export while a mutable project changes the snapshot. Temp file then publish transaction; clean up on failure/process restart. Optional audio later follows source trim and explicit mix policy; silence default.

## Acceptance

10-second 30 fps synthetic export has 300 frames, monotonic PTS, duration within one frame, no unintended duplicates/drops, correct corner chart and no partial output after cancellation. Repeat on Adreno/Mali and low-memory device, log encoder/GPU and measured throughput. Bitstream byte equality across hardware encoders is not promised; deterministic scene timing is.

## Slice 6A — direct-surface diagnostic candidate

Added bounded rational Kotlin VideoRate, checked arithmetic, strict streaming sample oracle and 2,000 independent BigInteger vectors. Existing integer timeline delegates to the same rate. Isolated Android test opens a separate original fixture RenderSession on an AVC Baseline encoder surface (320x320, 30fps, one second, no B-frames), drains on a dedicated worker, injects a 100ms producer stall, requires exact codec timestamps with a known +1us origin and checks actual MediaExtractor timestamps and dimensions after mux. No UI export, no 1080p claim, no hardware selection claim, no decoded marker claim. MP4 timescale quantization may make exact comparison fail; retain evidence and measure before setting any tolerance. RenderSession uses pinned Filament presentation-time API before beginFrame; no frame skip/retry accepted. Existing tests unchanged; separate one-test diagnostic added to native gate, raw trace and MP4 preserved. Requires compile and runtime evidence, then independent pixel decode/markers, measured timescale, 300-frame run, physical devices, cancellation, snapshot and publish path. Sources: https://developer.android.com/reference/android/media/MediaCodec ; https://developer.android.com/reference/android/media/MediaCodecInfo.VideoCapabilities ; https://github.com/google/filament/blob/v1.81.1/filament/src/details/Renderer.cpp ; https://github.com/google/filament/blob/v1.81.1/filament/backend/src/opengl/platforms/PlatformEGLAndroid.cpp .

## API 26 codec configuration correction

Native run [47567675378](https://github.com/smresponsibilities/androidmocks/actions/runs/47567675378) on 09f7258: API36 passed all 23 tests including actual 30-frame AVC and exact codec + MediaExtractor PTS. API26 failed at MediaCodec.configure (EncoderSurfaceProbeTest.kt:59, CodecException 0x80001001), before renderer or encoder surface creation. Earlier 22 tests passed. Legacy AOSP ACodec setupAVCEncoderParameters explicitly rejects a supplied profile without level (https://android.googlesource.com/platform/frameworks/av/+/6dc6c38/media/libstagefright/ACodec.cpp). This is a source-supported likely cause, not confirmed on guest. Specify AVC Level 2.1 on SDK<29 (400 macroblocks/frame, 12000/s, 2Mbps fit limits). Preserve dimensions/rate/bitrate/profile, API36 configuration and exact timestamp oracle. Capture selected codec name, full format, advertised profiles, configuration failure diagnostics and logcat before gate checks. No blind retries or hidden fallback. Corrected runtime pending. Independent marker candidate 974a7933cde8e99e64e7105dad2bb53d4c2a81ef is held until baseline passes both APIs; reapply to corrected head. No hardware acceleration or 1080p claim.

## Slice 6C — export job contract candidate

Explicit 720p and 1080p SDR AVC 30fps portrait/landscape/square profiles; fixed dimensions, no silent substitution. Immutable scene/motion snapshot and optional prepared-screen SHA-256 identity, exact half-open timeline frame clock and payload-size estimate (not a storage guarantee). Pure job states preparation/encoding/verification/ready/publishing/success/failure/cancel require complete submitted frame count and verified actual count before publish. This state model does not itself perform I/O, enforce thread synchronization or guarantee transactional publication. Codec preflight enumerates surface-capable AVC encoders, checks alignment, size/rate, bitrate and complete format, labels acceleration as unknown before API29, preserves vendor preference within hardware/unknown/software classes. No production codec job or UI yet, no claimed codec support based on advertised capabilities alone. Four unit tests. Sources: https://developer.android.com/reference/android/media/MediaCodecInfo.VideoCapabilities ; https://developer.android.com/reference/android/media/MediaCodecInfo.CodecCapabilities ; https://developer.android.com/reference/android/media/MediaCodecInfo ; https://developer.android.com/reference/android/media/MediaFormat . Runtime gate still required.

## Native gate 47568961310 and correction

Exact 0c87d3d logs: API26 and API36 each passed the existing encoder probe and all other tests except Studio opticalFocusKeepsTransparentReadbackAndRetainedEngine (expected corner alpha 0, actual 255). Both overall gates failed. Legacy AVC profile+level correction is confirmed for tested emulator configuration. Pinned Filament v1.81.1 dofCombine.mat and PostProcessManager.cpp include translucent variants, so no proven upstream root cause; do not claim an upstream bug. Bounded explicit product policy: sharp transparent PNG; opaque export and preview retain optical mode. UI disclosure, unit policy and native four-corner transparent/opaque readback assertions; no pixel clamp or changed alpha threshold. True alpha-aware blur is unresolved. Preserve actual Studio screenshot artifacts from d9345f1. Reapply independent CRC screen marker candidate 974a793 onto corrected head, retaining legacy codec profile, diagnostics and moving-camera probe. Two independent 30-frame AVC runs, FFmpeg and ffprobe host pixel/PTS oracle, exact timing and raw evidence. No 1080p/physical or native marker certification yet.

## Slice 6C — shared staged-file verification candidate (B11)

Move the existing MediaExtractor timestamp oracle into production StagedAvcVerifier and reuse it in both native encoder experiments. Require one AVC track, exact dimensions, no unexpected rotation, first sync sample, no encrypted/partial samples, exact sample PTS/count, positive duration within one frame of the requested duration, and unchanged staged file length. Cancellation is checked before extraction, per sample and before success; caller owns the closed private file exclusively. Native probes retain all prior exact PTS/count assertions and add wrong-dimension, wrong-duration and cancelled-verification negative checks. This is container verification only, not decoding or transactional publication; independent FFmpeg marker gate remains mandatory. No new dependency or workflow. Source: https://developer.android.com/reference/android/media/MediaExtractor and https://developer.android.com/reference/android/media/MediaFormat . Rollback: revert this commit. Native evidence pending.

## Studio-authored 720p candidate gate

The normal Studio push suite launches the installed app and prepares a private
project with an imported screen and a continuous one-second camera move. Its
test-only Filament/AVC adapter asserts the prepared RGBA identity, cancels
after an actual muxed sample, verifies cleanup with no destination allocated,
and retries the same scene. The closed stage must pass Android sample
verification before atomic publication to the test's private cache. The host
then verifies exact container ticks, 30 distinct independently decoded screen masks (not RGB-byte differences),
both authored screen colors in all samples, and a visible change in framing.

This is a bounded single-scene Android API 36 gate, not arbitrary scene
parity, an OEM output-provider test, a physical GPU matrix, or release
approval. The encoder adapter and private sink are instrumentation-only;
no public MP4 control or file destination is enabled.
