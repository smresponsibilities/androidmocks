# S5 AVC drain preparation

Detached candidate; S4 physical-device acceptance is still required. The existing
320x320 Route A tests now call the shared production-source AVC drain instead of
a test-local muxing loop. The producer remains the original diagnostic render
session, including marker uploads, explicit +1 us origin, exact timestamps and
the deliberate stall. No test count or external decoded-marker oracle changes.

The drain owns MediaMuxer and codec output buffers on its worker. The producer
must retire before codec teardown, and the caller must join the drain before
codec stop/release. The new drain rejects unexpected format/dimension changes,
non-key initial access units, partial access units, out-of-range buffers, extra,
missing or out-of-order samples. It observes cancellation and an elapsed-time
poll deadline. It never claims that polling can interrupt blocked JNI or vendor
codec calls. A failed drain never produces a publishable result; caller must
delete the private stage. No codec substitution or timestamp tolerance.

Sources: Android MediaCodec and MediaMuxer API references,
https://developer.android.com/reference/android/media/MediaCodec and
https://developer.android.com/reference/android/media/MediaMuxer .

Pending: full producer/session lifecycle, stage cleanup, snapshot and screen
ownership, real HD/FHD native runs, user-facing progress/cancellation and Android
provider publication verification. The detached candidate has not run target CI.

## Isolated video scene snapshot

The detached candidate adds FrozenVideoScreen (private bounded byte copy, SHA256, fresh direct upload buffer) and VideoSceneRenderer. Exact plan hash and fitted device dimensions must match before opening Filament. The renderer owns a new owner-thread session and uses packaged high-LOD model and reflection probe, authored background/palette, lighting, contact shadows, focus, finish, glare and imported screen. Shares the exact Route A submit path with the old diagnostic probe, preserves +1us origin and rejects skipped submissions. Explicit output-aspect vertical FOV is the initial video framing contract; current still-crop parity not claimed. No Activity or editor native handle retained. NativeCleanupFailure/Error must escape, not trigger speculative teardown. Caller still needs codec lifecycle, stage cleanup, full native regression, verified publication and UI. Three pure snapshot test methods are added; no Android target compilation or native execution yet.

## Route A owner lifecycle

Adds worker-only RouteAVideoEncoder: exact advertised codec selection, private unique stage, concurrent AVC drain, isolated owner-thread renderer, sequential submissions and state updates, EOS, drain retirement before codec stop/release, then full staged container and byte verification. Returns exclusive StagedVideo only in READY_TO_PUBLISH. User cancellation is cooperative: producer stops before aborting the drain; no assertion that blocked JNI can be interrupted. Uncertain native teardown or drain retirement is fatal and retains stage rather than racing native resources. Normal failure/cancellation deletes private stage; caller owns successful stage until publication/close. No automatic format fallback. New production-path instrumented HD portrait/FHD landscape and pre-start cancellation tests are not wired into CI yet. No physical or target execution, decoded pixel certification, in-flight cancellation regression, UI or SAF implementation. Detached preparation only.

## Gallery-only video interface and retained controller

Motion inspector offers Export video for nonempty timelines on API29+. HD/FHD and portrait/landscape/square options, silent opaque 30fps, explicit output-aspect framing. Retained controller uses app context, immutable scene and read-only prepared pixel duplicate copied on worker; serializes cancellation with beginning publication via VideoCommitGate. Progress dialog remains through configuration change, cancel is cooperative before publication and disabled after the boundary; no interrupted native teardown. Verified Gallery result reported only after publication, stage cleanup warning distinguished from publication failure. Normal S4 still UI kept; API26-28 video picker/SAF unsupported in this candidate (still export unchanged). Three new pure gate test methods including 100 concurrent races. Target Android compile and all runtime tests pending; no physical certification, no CI branch move. Publication orphan recovery, in-flight cancel device test and provider validation remain required.

## Production-path native gate and failure classification

New instrumentation preserves HD/FHD output copies and verifies an actual cancel after first submitted frame, with private stage deletion. API29+ Gallery round trip checks IS_PENDING cleared, exact readback identity and row deletion. API26 expects four production tests, API36 five (only Gallery is SDK-filtered). Existing smoke invokes suite, retains MP4s, checks crash buffer, runs ffprobe and independent full decode (no decoded-frame identity claim for production clips yet). Existing 320x320 marker oracle and all S4 gates preserved. Controller no longer classifies arbitrary errors as cancellation; requires InterruptedIOException and no cleanup errors, preserves suppressed stage cleanup failure. Drain ExecutionException unwrapped to keep Error/native ownership fatal. Detached candidate, target CI not yet run; no physical signoff. Provider crash/orphan cleanup and rotation UI tests remain outstanding.

## Final bounded S5 run — legacy portrait admission blocked

fa298d9 / 47659349732: fast build and strict lint SUCCESS; actual JUnit XML 107 tests, 0 failures/errors/skips. API36 all five production tests PASS, signed release double launch PASS. API26 production tests 2/4: full HD landscape and pre-start cancellation PASS; HD portrait fails before rendering, first-frame cancel blocked by same no-advertised-encoder failure. Original 320x320 exact marker CRC/timestamp gates and Studio suite passed both. API26 signed release step not reached. All three artifact ZIP digests/CRC verified, 58+381+362 members, exact source and APK checksums matched. Independent FFmpeg/ffprobe decoded nine frames at 0..266666 us in all three valid clips; one silent AVC track, requested dimensions, initial keyframe, no B frames, visible device and coarse motion variation. API26 HD file is only an 80-byte ADB error placeholder, not video. Legacy diagnostic OMX.google.h264.encoder observed, not proven production selection. Goldfish source examples advertise 1920x1088 max dimensions (https://android.googlesource.com/device/generic/goldfish/+/refs/heads/android13-qpr3-s14-release/camera/media_codecs_google_video_default.xml); different system image, not proof of actual failing predicate. This detached diagnostics candidate logs first rejection and advertised width/height/alignment/bitrate/rates/profile-level for all six output profiles; no eligibility policy, resolution, tests or smoke gate weakened. No third fix-up push: S5 is blocked pending scope review and physical S4 acceptance. S4 integration 8c164a0 remains certified.

## Capability-aware product interface (detached scope review)

Android's areSizeAndRateSupported is exact width/height/rate admission (https://developer.android.com/reference/android/media/MediaCodecInfo.VideoCapabilities). Existing AndroidX camera code separately considers whether swapped dimensions are supported, but rotating an encoded file would violate this app's zero-rotation/exact-dimensions contract. No such fallback is introduced. VideoExportOptions queries all six exact profiles off the UI thread, disables unadvertised options and Save until the selected profile is admitted, and shows loading/no-profile states. No auto-switch, no rotation metadata, no forced codec, no broadened native support claim. RouteAVideoEncoder still rechecks capabilities at job start. Three pure enumeration/filter tests added. The historical API26 portrait and cancel failures remain blocking for the original full matrix; the tests are not changed or skipped. API29+ is already the Gallery-only product UI scope; explicit future review is required to separate legacy capability rejection tests from mandatory supported-profile encoding, or extend legacy portrait through an independently validated implementation. No third CI fix-up push, Android compile or new native run.
