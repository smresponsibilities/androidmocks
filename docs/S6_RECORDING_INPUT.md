# S6 — Recording input (B09-T01/T02/T03)

Detached preparation; S5 is still blocked by its original API26 HD portrait gate and S4 physical signoff. No changes to the certified integration branch or CI.

## First implementation: bounded source admission and presentation clock

RecordingImport inspects a private regular staged file, not a provider URI. Initial subset: one AVC video track (other non-video tracks ignored), max 200 MiB, 4096 edge / 8,388,608 pixels, five minutes and 36,000 samples, first sync sample, no encrypted or partial samples. Reject known non-SDR transfers, HDR static metadata and BT2020. Missing color metadata is unknown, not proof of SDR; decoder output validation is still required. Keep orthogonal display rotation as metadata; no rotation conversion implemented yet. MediaExtractor sample timestamps are presentation timestamps (https://developer.android.com/reference/android/media/MediaExtractor); format keys and transfer constants (https://developer.android.com/reference/android/media/MediaFormat). This is extractor admission only, not a container or decoder security guarantee.

RecordingTimeline stores immutable sorted unique presentation timestamps, normalizes a nonzero origin once, rejects duplicate PTS and leading reordered frames, requires all timestamps inside declared relative track duration. The chosen subset does not assert support for arbitrary MP4 edit lists. RecordingTrim is non-destructive and half-open; a trim between source samples retains the preceding source frame, then advances only on actual PTS. No fixed-FPS assumption, interpolation, implicit speed change, or looping. Six JVM test methods cover VFR, reordering, mutation, trim boundaries, malformed timestamps and sample/duration bounds.

## Next implementation boundary

Use existing ProjectStorage ingest with inspection before promotion and lease held through project commit; design typed video media schema without breaking S2 photo restore or GC. Only then add a bounded sequential decoder with decoded PTS identity, explicit rotation/color/crop/stride handling and owned fitted pixels. Keep one renderer owner and do not use nearest-keyframe bitmap extraction as a frame-accurate video decoder. Use actual VFR source with CRC markers, verify output samples independently. Require camera timeline duration equal to trim duration or explicit user-selected synchronization policy. No UI, persistent recording schema, MediaCodec decoding, Filament stream or playback integration in this commit. No Android compile or instrumentation run.
