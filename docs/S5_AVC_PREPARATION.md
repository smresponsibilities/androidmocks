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
