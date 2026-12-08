# Post-Wave 3 independent audit — 2026-12-08

Run #66 https://github.com/smresponsibilities/androidmocks/actions/runs/48058099670, source cd8b5ce30ac4d870948906bf1046af45c41fd4c3, fast artifact 16166433677 (145 JVM tests, no failures/errors/skips; both lints clean), API26 artifact 16167673350 and API36 artifact 16167893555.

## Evidence reviewed

Downloaded the actual fast and both emulator ZIPs. Source-commit matches all three. SHA256: fast cead81b48209445631a250e8d705f8ae39ad3549720e8c6cea3eaa3f4f843066; API26 437aec903821ffde74bebba30ce8fe2a8ec27bb5227b70376939e0d8968e4515; API36 50bc1b0a59f795ea6ee2961edb3a8cd09a75ce35ab13cafd45b2cc125ece1feb. JUnit XML 145 tests, 0 failures/errors/skips; strict lint debug and release both No issues found. Both Studio 7/7 and PixelCopy 7/7, API36 recording 3/3, production video 5/5, batch 1/1, Gallery 2/2, hero video 2/2. All workflow jobs successful including one-off sideload. This is not a physical or production-signing certification.

## Actual defects and limitations

- FD: API36 scalar 129→133, fitted growth 4, threshold 2, suspected-growth; histogram fixture 128→132, device class 38→42; normal pipes 2→2, sockets 10→10, anon and other stable. API26 scalar 50→50, inconclusive due to missing EGL/GL/GFX. scripts/collect_fixture_telemetry.py explicitly returns 0 for a structural pilot. No threshold change or causal attribution; no zero-leak claim. Retained stress is a distinct passing gate. Do not repeatedly rerun emulator pipe forensics.
- B1: RecordingExportTest.kt lines 21–60 checks quadrants and CRC32(index, PTS) on AVC and HEVC input, not pixel-exact framebuffer CRC or native four-edge border. YUV unit tests exist; nonaligned native crop/calibrated limited/full-range corpus still needed.
- B2: RecordingDecoder.kt line 84 validates track metadata; line 132 INFO_OUTPUT_FORMAT_CHANGED is Unit. Negotiated output profile/transfer validation incomplete; test true HEVC-backed export and mislabeled output. No claim of HEVC alpha or real-world HDR compatibility.
- B3: RecordingExportTest.kt lines 195–216 injects ENOSPC and checks retirement <2s, private stage and pending rows. Genuine full filesystem and failure during journal/publish are not covered by this fault hook.
- B4: FixtureViewport.kt lines 740–783 creates mipmapped texture and duplicate material, flushes twice and destroys old resources on each setScreen. Preview uses this path; actual allocation churn is confirmed, performance impact not measured. Profile then use stable texture only with explicit lifetime safety. Native test checks trim sequence and reopening decoder, not human preview FPS.
- C1: StudioScreenHitTest has two JVM methods; actual picker launch and coalesced gesture history in native test not demonstrated. C2: batch 1 native method, two actual images and rejection of eleven, no ten-image cancellation/rotation/peak memory certification.
- Visual: actual API36 contact sheet reviewed (phone editor, pose, video, tablet, font200, hero and rear still). Landscape model occupies little viewport; pose capture overlaps outgoing Device and incoming Pose inspector (transition capture, not proof of permanent overlap); large-font tap setting clipped at fold; rear shading flat, weak metal/lens definition. Field Notes visible; compact toolbar and aspect pill visible. Need settled screenshot and quantitative framing/shadow comparison before declaring competitor parity.

## Historical CI repairs

Runs 58–65 Yaw/Move accessibility, UseKtx, API27 constants/redundant SDK checks, compact mode button and scoped Gallery cleanup are prior reported checkpoints. Run 65 failure logs were previously inspected; Run 66 native regression passes. Full historical diff-by-diff review, including Run 64 and exact threshold history, is not repeated in this pass; no blanket root-cause certification. No production source or gates changed by this audit.

## Roadmap reconciliation

| Scope | Verified-done | Partial | Open | Blocked |
| --- | ---: | ---: | ---: | ---: |
| Principal | 2 | 38 | 8 | 2 |
| Leaf | 4 | 60 | 26 | 2 |
| All | 6 | 98 | 34 | 4 |

The canonical JSON retains 50 principal and 92 leaf IDs, dependencies and original acceptance. Each has a postWave3Audit entry. Partial and blocked changes are conservative; no new verified-done promotion. Verified ledger closure 4.2% (not feature completion). Public readiness cannot be defensibly quantified without an agreed release-scope denominator. Parent-level evidence is explicitly not leaf-level proof. Deferred scope remains in original ledger and is separately labeled. Full line-by-line source, external competitor claims and store-policy revalidation are not completed; do not treat supplied competitor/pricing/policy report as independently verified or infer no competition. See [release blockers](RELEASE_BLOCKERS.md), [physical plan](PHYSICAL_DEVICE_TEST_PLAN.md), [user assistance](USER_ASSISTANCE_REQUIRED.md).

## Three next batches

1. Release foundations: FD/physical evidence and dependency closure; actual AAB split alignment, licenses/privacy and redacted diagnostics; settled visual regressions; stable signing decision. Ship still-only if approved, not automatically.
2. Video and batch hardening: negotiated codec format guard, native nonaligned crop/color/HEVC output, true storage failure/cancellation, 10-image/rotation stress, profile and safely reuse preview textures. Keep all gates.
3. Distribution and polish: final hardware/multiwindow tests, stable signed install and upgrade, store metadata and current official channel rules; optional competitor differentiators only after blockers. No production tag or merge without approval.

## Release-hardening execution order — 2026-12-08

Run 66 remains the reference, not release certification. First independent code ticket: B03-T02-S03 / B09-T03-S01 / B11-T01-S01 — validate negotiated decoder SDR/profile metadata on output-format change and on each decoded buffer; distinguish compressed input from raw output; retain strict 8-bit YUV image admission. Add adversarial format assertions to existing native recording suite. Next: AAB/split alignment and license/provenance closure; B08-T03-S01 storage and journal failure injection; C2 ten-image cancellation/rotation; B4 texture reuse only after ownership and profiling evidence; settled visual/accessibility tests. FD growth remains suspected and requires matched controls and physical evidence, not a threshold change. No ticket promoted without actual tests and dependency acceptance. Work on a bounded candidate branch; no main mutation, merge, tag, paid service or production signing.

## Run 67 incremental checkpoint

2026-12-08: candidate 9fdb0e370b2bb506c217c7db05c6f135b646e031 implements compressed-input and negotiated raw-decoder SDR validation; Run 67 (48066113464) fast build and API26 passed, API36 still running at audit. Do not infer still-photo P3/ICC/Ultra HDR completion or HEVC export/hardware acceptance.

2026-12-08 next gate: bundleRelease, SHA256-pinned Google bundletool 1.18.3 (official asset digest a099cfa1543f55593bc2ed16a70a7c67fe54b1747bb7301f37fdfd6d91028e29), validate AAB, require PAGE_ALIGNMENT_16K, build default split APK set with ephemeral audit signature, check every APK with existing ELF/zipalign gate and compare all native payload hashes against bundle. Preserve artifacts/checksums. No actual 16KB device or production signing claim.

Run 67 completed SUCCESS at 9fdb0e370b2bb506c217c7db05c6f135b646e031: fast and API26/API36 plus sideload signing all green. API36 job 147480864622 actual log: Studio 7/7, PixelCopy 7/7, production video 5/5, recording 3/3, signed R8 twice. FD growth diagnostic threshold 2 exceeded, remains unresolved. One-off preview artifact 16171792967.

Bundle packaging candidate 84753809759146ae748628178d2a8450cf226744 adds mandatory bundleRelease/config/actual split checks in existing fast build. Five isolated synthetic archive tests passed locally with alignment audit mocked; both exact remote Git blob hashes match host source. Actual Android AAB, generated split and native alignment result pending CI. No production key retained.
