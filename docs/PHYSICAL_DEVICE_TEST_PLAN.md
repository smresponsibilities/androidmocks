# Physical device test plan

Use signed preview artifact 16166234985 from Run 66. One-off signature; uninstall may be required for future production upgrade. Use synthetic or non-sensitive media only. Record device, SoC/GPU, OS, RAM, available storage, app source revision and result; avoid personal identifiers. Test in airplane mode.

1. Cold launch, Field Notes, import photo, front/rear orbit, pan/roll, undo, switch tabs/modes, rotate and split-screen five times. No black screen/crash, stable project and canvas bounds.
2. Export transparent PNG, opaque/Play PNG, JPEG, then two and ten images. Verify dimensions, alpha, identities, exact count and absence of abandoned pending rows. Cancel mid-batch and rotate; report completed outputs without guessing.
3. On API29+ import Android SDR recording, iPhone SDR HEVC and known HDR/Main10. Verify rejection for unsupported HDR; trim and preview 15–60s, export 1080p30, cancel halfway. Record wall-clock export time and visible dropped frames. API26–28 must reject video before staging.
4. Measure real GPU/native/PSS/FD trend with repeatable warmup and device identifiers, collect redacted logcat/Perfetto if possible. Do not fill a personal phone's storage; controlled disk-full test belongs on disposable test environment.
5. Repeat signed build launch and export after process kill; stable-key upgrade/migration only when production signing is configured. No personal key or passwords shared.
