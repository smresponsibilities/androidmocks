# Studio shipping plan

Eight user-visible slices replace micro-ticket scheduling, not historical evidence or mandatory safety gates. One active integration branch feat/studio-integration. Original 142-ticket ledger remains the audit backlog; update in batches at slice completion. Freeze further emulator-only pipe forensics and dependency version churn. Candidate Filament is **1.81.1**. Scoped Netty/BC graphs and 14 binaries independently verified; full regenerated metadata/locks and actual UTP execution remain open. Security init scripts included in CI; do not install unapproved locks. Physical tests, strict lint, privacy, 16 KB alignment and native tests remain gates. Fast build uploads candidate APKs and checks pinned verified AAR digests. Full matrix on ready-for-review or dispatch (manual dispatch depends on workflow availability on default branch).

| Slice | User deliverable | Gate |
| --- | --- | --- |
| 1 | Studio shell, live three-device viewport, camera, history, solid backgrounds | JVM, Python, lint, APK, API26/36 smoke plus Studio |
| 2 | Photo import and live contain/cover screen | bounded decode, EXIF, sRGB, privacy |
| 3 | Transparent PNG export and Gallery/SAF | exact dimensions, alpha edges, Y orientation |
| 4 | Original premium details, lighting, shadows, backgrounds, presets | physical still studio and color fidelity |
| 5 | Timeline, keyframes and still at playhead | deterministic math and UI |
| 6 | Hardware 1080p30 H.264 export | marker/PTS, cancel, actual hardware |
| 7 | Screen recording textures | VFR, transforms, trim |
| 8 | Local autosave, batch stills, signing/release | hardware, release and privacy gates |

Deferred until after usable still/video: sensors, multi-device, foldables, text/stickers, third-party GLB import, portable archives, HEVC alpha, 4K60, RC Media3/CodecDB. Do not erase original backlog. Route B first as product decision; upstream timestamp fix is in 1.81.1, so Route A is not categorically broken.

Slice 1 integrates camera/reducer, persistent viewport, native model replacement, three original high-LOD generated candidates, debug-only legacy fixture route, Compose tabs and history. Export tab explicitly unavailable until slice 3. Rotation restores camera/device/background but not undo stack. No photo import or export yet. Existing original tests and full emulator stress workload retained but not repeated on each push. No paid service or release. Rollback: revert slice commits; previous audit refs remain.

Fast-build/runtime split: slice 1 fast build 300c0b4 passed (run47538737149), but separate API26 build failed before emulator with Central POM HTTP429 (run47539289106). Fast workflow now uploads the application, instrumentation and release APKs with exact revision and SHA256 manifest. Runtime jobs require a successful same-source push workflow, verify artifact ZIP published digest, source commit and APK hashes, reuse strict lint evidence and rerun packaged asset, permissions and alignment checks before the unchanged instrumentation workloads. No dependency download/rebuild in runtime jobs. This is not lockfile approval or physical certification.
