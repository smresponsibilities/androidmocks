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
