# Video pipeline

Media3 Transformer supports trimming/transcoding and effects over Android codecs. It is a candidate for import normalization and audio operations; it is not automatically a deterministic 3D compositor. Use MediaExtractor/MediaCodec or Media3 adapters for the frame provider where explicit timestamp selection is necessary. Filament Stream/external textures are the first preview spike. See [technical sources](RESEARCH_SOURCES.md).

## Import and decode

Read dimensions, duration, rotation, color metadata and track availability before allocation. Preserve variable frame rate (VFR) timestamps. Trim start inclusive/end exclusive; seek to prior sync sample and decode forward. Resolve frameAt(t) to the most recent decoded sample not later than t (document gap policy). Respect crop and SurfaceTexture transform; never use a random current frame for export. Preview may drop frames; export may not silently do so. Handle EOS, seek flush, codec reconfiguration and cancellation. Copy imported media only when needed for durable project ownership, with user-visible storage cost.

Current groundwork: `VideoTrimTimeline` is the pure integer-microsecond trim model (bounded 0.1–60 s range, deterministic monotonic frame presentation times at 1–60 fps, JVM tested) and `VideoClipLoader` walks at most 10,000 sync samples of the first video track through pure `VideoClipAnalysis` (duration, CFR/VFR classification, strictly increasing timestamps; JVM tested). The OUTPUT panel imports a recording with the system document picker, persists it hash-addressed in app-private storage (64 MiB cap, user-visible storage cost notice) and exposes trim sliders backed by project schema v3 with v0–v2 migration. On-device preview plays the imported file muted through a MediaPlayer and a GL external-OES SurfaceTexture on the screen plane with DOF sampling and the same corner mask; the player is stopped on background, on error and on GL-surface recreation, and stills export deliberately keeps the screenshot because exports must never sample a random current frame. The on-device preview has no CI instrumentation yet because no synthetic MP4 fixture is generated in androidTest; the codec export job remains open and stays gated by the M0 timestamp spike on hardware. Recordings are deliberately excluded from portable archives at both export and import until archive rights and size budgets are reviewed.

## Synchronization

Use integer microseconds for source time, rational frame rate and explicit decoder acknowledgements; reject stale frames after seek using generation IDs. Bound decoder queues, wait for expected texture updates with timeout, and cleanly fail on deadlock. Audio muted by default for M4; later optional AAC track with trimmed alignment. HDR tone mapping is opt-in/explicit until validated.

## Acceptance

Use synthetic VFR clip with burned-in timestamps, rotated source, B-frames, corrupt input and short trim. Verify every rendered output sample corresponds to defined source frame selection, repeated export uses identical timeline decisions, no drift or leaked decoder surfaces. Test device codec variation; see [export](VIDEO_EXPORT.md).
