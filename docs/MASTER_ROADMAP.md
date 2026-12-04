# Executable master roadmap — reviewed intake

Source: external audit Parts 1–3 supplied 2026-12-04; implementation agent reconciliation, not independently verified upstream claims. Existing M0–M6, B01–B15 and T01–T12 remain canonical. This expands them into 50 stable tickets, not GitHub issues. Detailed original review remains in conversation; this is a normalized execution ledger, not a claim that the reviewer delivered 80–150 leaf subtickets. Before implementation expand each ticket into scoped subtasks with exact API signatures, research queries, negative tests, commands and rollback. No automated merge/tag; user approval required.

## Verified checkpoint

- Research PR #1 2315c2f; foundation PR #2 97082ba; fixture PR #3 dc4cee6; video PR #4 ad4b708; renderer PR #6 e5931483 (all previously green, unmerged). Renderer CI [47356405043](https://github.com/smresponsibilities/androidmocks/actions/runs/47356405043) verified 6 host tests per API, 4 ROI captures, Java/native crash checks and return to foundation. Two initial captures required retry. B02-T01 verified; B02-T03 partial. No physical GPU certification.
- Dependency candidate d8a09d9: 446 coordinates, 21 advisory matches, strict clean assembly passed but 3 freshness lint failures; no lock acceptance. Baseline 399/17. Filament 1.75 spike pin, SDK36. New SDK, AGP, Filament, Media3 claims are research inputs, not approved versions.

## Corrections and decisions

- B02-T02: do not catch all Throwable and blindly continue JNI destruction; verify dependency order and failure semantics. Existing beginFrame/loadResources/destroySwapChain+flushAndWait safeguards stay.
- B02-T03: flush plus one vsync is not a presentation fence. Use correct-pixel observation and generation-aware readiness; no claim of first-attempt proof yet.
- EXTRA-T01 precedes B02-T05; removes proposed circular dependency. FD leak telemetry before stress. Reusing Engine does not prove swapchain FD leak eliminated.
- EXTRA-T02: actual ELF and ZIP checks now; AAB/split and 16KB device execution remain release gates. Current smoke artifacts do not contain APKs. Build actual candidate.
- EXTRA-T03 absorbed into B04-T01; EXTRA-T04 into B03-T02; EXTRA-T05 into B11-T01; EXTRA-T06 into B07-T01/QA-T03. Verify all cited late-2026 versions and APIs against exact official sources. No claim that upgrade removes every lint/advisory issue.
- B01-T01: selected runtime graph and actual APK mapping are different evidence, not inferred from class names alone; unknown severity/applicability requires review. B01-T02: spot checks insufficient for complete verification metadata provenance.
- B08: setPresentationTime/display clock, standalone view, texture sharing, Media3 and codec timestamps need independent tests. No route pre-approved. Test VFR source, encoded visual markers and demuxed PTS; do not hide duplicates by sorting.
- SAF does not guarantee atomic publish, HDR gainmap removal is not general tone mapping, EXIF may be applied by decoder, geometry/heap/fps/FD thresholds are proposals until measured. Correct contradictory 1080x1920 padding example (1920 divisible by 16; use actual codec crop metadata). No 100% zero-copy promise.

## Integration and lanes

Review PRs 1/3/4 independently; after explicit approval integrate and reconcile overlapping fixture files in stacked PR6. B01 lock/security gate before production renderer integration. Do not merge merely because the reviewer says zero conflicts. Revalidate exact combined tree. Lane A pure Kotlin B05/B10/B13, lane B original B06/B07, renderer/codec critical path B01/B02/B03/B04/B08/B09/B11/B15. QA and security cross-cutting. Physical GPU evidence blocks certification, not independent test development. No paid services or device claims.

## Execution protocol

For each ticket: read exact files and tagged upstream API; identify confirmed vs suspected defect; write negative regression first where feasible; implement smallest bounded correction; run local deterministic tests, strict compile/lint, asset and privacy gates before emulator; retain every failure and exact head; physical checks separate. On unknown or failure search targeted upstream symbols and issue history, compare actual versions and logs, only retry documented transients; stop on checksum mismatch, native crash, invalid PTS or resource leaks; do not weaken assertions. Use explicit approval for merge/release. See existing [testing strategy](TESTING_STRATEGY.md) and [backlog](IMPLEMENTATION_BACKLOG.md).

## Ticket inventory

| ID | Priority | State | Depends on | Scope |
| --- | --- | --- | --- | --- |
| M0-T01 | P0 | open | — | Filament version and native-window fix |
| B01-T01 | P0 | open | M0-T01 | Separate selected runtime/build/test inventory |
| B01-T02 | P0 | open | B01-T01 | Review lockfiles and verification metadata |
| B02-T01 | P0 | verified-done | — | Native crash and return-to-foundation detection |
| B02-T02 | P0 | open | B02-T01 | Native teardown and partial initialization |
| B02-T03 | P1 | partial | B02-T02 | Presentation readiness and viewport ROI |
| B02-T04 | P1 | open | B02-T03 | Demand rendering and pointer/camera persistence |
| B02-T05 | P0 | blocked | B02-T04, EXTRA-T01 | Lifecycle/asset stress and hardware |
| EXTRA-T01 | P0 | open | M0-T01 | FD leak measurement and SDK migration |
| EXTRA-T02 | P0 | open | M0-T01 | 16 KB binary and packaging audit |
| B03-T01 | P0 | open | B02-T04, B01-T02 | Scoped photo ingress |
| B03-T02 | P0 | open | B03-T01 | Bounded decode and EXIF/color |
| B03-T03 | P0 | open | B03-T02, B02-T04 | Screen material/texture mapping |
| B04-T01 | P0 | open | B03-T03 | Offscreen render target feasibility |
| B04-T02 | P0 | open | B04-T01 | Readback/PNG color and lifetime |
| B04-T03 | P1 | open | B04-T02 | Still framing and publish transaction |
| B05-T01 | P1 | open | B01-T02 | Immutable domain reducer and undo |
| B05-T02 | P1 | open | B05-T01 | Camera math |
| B05-T03 | P1 | open | B05-T02, B02-T04 | Accessible Compose editor |
| B06-T01 | P1 | open | B02-T05 | Original procedural device factory |
| B06-T02 | P1 | open | B06-T01 | GLB validation and provenance |
| B07-T01 | P2 | open | B06-T01 | Studio IBL and compression |
| B07-T02 | P2 | open | B07-T01, B04-T02 | Shadows and screen color |
| B07-T03 | P2 | open | B07-T02 | DOF, adaptive AA and background |
| B08-T01 | P0 | open | B02-T05, B04-T01 | GPU-to-codec feasibility |
| B08-T02 | P0 | open | B08-T01 | Rational Kotlin timebase and marker oracle |
| B08-T03 | P0 | open | B08-T02 | Backpressure and hardware certification |
| B09-T01 | P0 | open | B08-T02 | VFR source frame provider |
| B09-T02 | P0 | open | B09-T01, B03-T03 | External texture and transform |
| B09-T03 | P1 | open | B09-T02, B05-T03 | Preview/export clock and HDR/trim |
| B10-T01 | P1 | open | B05-T02 | Deterministic timeline |
| B10-T02 | P1 | open | B10-T01, B05-T03, B04-T03 | Timeline authoring and playhead export |
| B11-T01 | P0 | open | B08-T03, B09-T03, B10-T01 | Codec profiles |
| B11-T02 | P0 | open | B11-T01 | Video export jobs and transaction |
| B12-T01 | P2 | open | B10-T01 | Motion sensor fusion |
| B12-T02 | P2 | open | B12-T01, B10-T02 | Motion recording |
| B13-T01 | P1 | open | B05-T01, B10-T01 | Project index and atomic autosave |
| B13-T02 | P1 | open | B13-T01 | Migration and relink |
| B13-T03 | P1 | open | B13-T02 | Portable archive hardening |
| B14-T01 | P2 | open | B06-T01, B10-T01, B03-T03 | Multi-device and picking |
| B14-T02 | P2 | open | B14-T01, B04-T03 | Text and sticker layers |
| B15-T01 | P1 | open | B07-T03, B11-T02, B13-T02 | Onboarding and accessibility |
| B15-T02 | P0 | open | EXTRA-T02, B01-T02 | Release build and signing |
| B15-T03 | P0 | open | B15-T01, B15-T02, B12-T02, B14-T02, B13-T03, SEC-T01, SEC-T02, QA-T01, QA-T02, QA-T03, REL-T01 | Final hardware/offline distribution |
| QA-T01 | P1 | open | B02-T03 | Visual golden harness |
| QA-T02 | P0 | open | — | Adversarial input corpus |
| QA-T03 | P1 | open | B02-T04 | Performance protocol |
| SEC-T01 | P0 | open | B01-T02, EXTRA-T02 | Supply chain and cache gate |
| SEC-T02 | P1 | open | — | Log redaction audit |
| REL-T01 | P1 | open | — | Release gates and checkpoints |

## Ticket execution notes

### M0-T01 — Filament version and native-window fix

**Implementation:** Read tagged JNI/backend source and published AAR metadata; test installed SDK availability, record version compatibility and exact upstream fix.

**Verification:** SDK listing, AAR metadata, actual binary alignment, source diff; accept ADR only with evidence.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B01-T01 — Separate selected runtime/build/test inventory

**Implementation:** Collect selected resolved graph per configuration, advisory IDs and severity with unknown severity fail-review; map actual DEX/native artifacts, do not infer package absence from coordinate strings.

**Verification:** Synthetic vulnerable runtime vs test-only cases, graph and APK evidence, dependencyInsight; stop on unknown attribution.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B01-T02 — Review lockfiles and verification metadata

**Implementation:** Verify every accepted artifact against independent authoritative provenance, regenerate exact pinned locks, enforce strict clean build; no blind spot-check clearance.

**Verification:** Clean online then populated-cache offline build, checksum tamper must fail; record all unreviewed entries.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B02-T01 — Native crash and return-to-foundation detection

**Implementation:** Check Java/native crash buffers and live logs, fresh hierarchy, process survival after teardown.

**Verification:** 6 host tests and both real emulator pixel gates verified at e5931483; CI 47356405043.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B02-T02 — Native teardown and partial initialization

**Implementation:** Model resource dependency order from tagged source; inject each allocation/cleanup failure, preserve original exception and never continue unsafe JNI calls after uncertain destruction.

**Verification:** Owner-thread tests, fault injection, native stress; no blanket Throwable swallowing or duplicate camera destruction.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B02-T03 — Presentation readiness and viewport ROI

**Implementation:** ROI and stale hierarchy fixes already verified; distinguish submitted vs observable correct pixels; test bounded PixelCopy readiness, reject stale generation; decide surface creation timing with evidence.

**Verification:** Actual pixel readiness with timestamps; first capture after verified readiness, retain failed captures; no flush+vsync guarantee.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B02-T04 — Demand rendering and pointer/camera persistence

**Implementation:** Dirty generation scheduler with bounded skipped-frame retry, active pointer ID handoff, save finite camera state and restore on recreation.

**Verification:** Idle counter, drag/reset/zoom changes, handoff and Activity recreation; preserve screenshot gates.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B02-T05 — Lifecycle/asset stress and hardware

**Implementation:** 100 surface recreations/50 reloads; record native heap, PSS, FD counts, GPU/resource counts, warm-up and trend; physical Adreno/Mali.

**Verification:** No crash/ANR, bounded resource growth with calibrated threshold, full evidence on both physical GPU families.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### EXTRA-T01 — FD leak measurement and SDK migration

**Implementation:** Add telemetry before stress rather than depend on finished stress; compare tagged native-window fix; isolated SDK37 install probe, coordinated toolchain/AAR candidate if available.

**Verification:** /proc/self/fd trend across cycles, exact package availability, CI and hardware on selected candidate; no presumed fix from engine reuse.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### EXTRA-T02 — 16 KB binary and packaging audit

**Implementation:** Check every packaged native ELF PT_LOAD alignment and zipalign -c -P 16; release AAB config and generated split APKs later.

**Verification:** Malformed/4K-aligned synthetic negative tests; exact APK report; 16K runtime still required.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B03-T01 — Scoped photo ingress

**Implementation:** Photo picker/SAF fallback; bounded private staging copy, atomic content hash, no broad permissions; handle grant denial, cancellation.

**Verification:** Provider fixtures transient/persistable/corrupt/oversize and permission audit.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B03-T02 — Bounded decode and EXIF/color

**Implementation:** Verify all 8 orientations without double application; account for peak allocations; explicit SDR sRGB/Gainmap policy, reject malformed and huge images.

**Verification:** Eight corner charts, P3/alpha/HDR, oversized/truncated images on API26/36.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B03-T03 — Screen material/texture mapping

**Implementation:** Versioned matc/Texture API; contain/cover and UV chart; owner-thread upload completion and replacement lifetime.

**Verification:** T01, aspect/corners/color, 50 swaps and resource trend.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B04-T01 — Offscreen render target feasibility

**Implementation:** Verify standalone render API, color/depth formats, isolated scene/view/skybox and alpha behavior; avoid mutating live preview.

**Verification:** Different viewport vs output size, real alpha/opaque samples, tagged API proof.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B04-T02 — Readback/PNG color and lifetime

**Implementation:** Bounded readback with callback ownership, empirical row order/alpha/color space; avoid double unpremultiply by Android Bitmap encoder.

**Verification:** T05 zero-alpha corners, edges over black/white, asymmetric chart, 20 exports.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B04-T03 — Still framing and publish transaction

**Implementation:** Check dimensions, overflow, peak memory; temp validation and MediaStore pending publication; SAF partial write limitations explicit.

**Verification:** Aspect landmark tolerance, cancellation/ENOSPC, provider cleanup failure, no silent corruption.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B05-T01 — Immutable domain reducer and undo

**Implementation:** Pure Kotlin model/action contracts, bounded history, gesture transaction and invariants.

**Verification:** Random action sequences, undo/redo symmetry, no platform imports.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B05-T02 — Camera math

**Implementation:** Unit quaternion, target and projection, pan/dolly/orbit, dynamic clipping from scene bounds; validate extreme aspect and finite values.

**Verification:** T02, pole passage, reset and projection landmarks.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B05-T03 — Accessible Compose editor

**Implementation:** Stable viewport identity, inspector navigation, numeric controls and insets.

**Verification:** Font scale/landscape/TalkBack, no reallocation or camera drift.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B06-T01 — Original procedural device factory

**Implementation:** Parametric rounded geometry, separate named slots, original generic phone/tablet/slab, topology/UV/LOD and visual quality.

**Verification:** Deterministic bytes, Khronos validation, winding/normal/dimensions, front/rear/oblique views.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B06-T02 — GLB validation and provenance

**Implementation:** Bound JSON, buffer views/accessors, images, indices, extension and URI rules; deny unsupported content before JNI; hash manifest.

**Verification:** Malformed lengths, huge allocations, external URI, unsupported extension, fuzz; zero native invocation on rejection.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B07-T01 — Studio IBL and compression

**Implementation:** Verify each CC0 asset and version-matched cmgen/KTX loader; measure quality/memory tradeoffs, no fixed unsupported 512KB promise.

**Verification:** Manifest, IBL rotation highlights, GPU memory/performance evidence.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B07-T02 — Shadows and screen color

**Implementation:** Verify shadow catcher, SSAO and color pipeline; choose measured screen fidelity without assuming invertible tone map.

**Verification:** T04 calibrated chart, transparent shadow alpha and black/white composition.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B07-T03 — DOF, adaptive AA and background

**Implementation:** Verify actual Filament DOF/AA support; local palette and gradient; quality tiers.

**Verification:** Focus chart, palette tests, GPU frame-time measurements.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B08-T01 — GPU-to-codec feasibility

**Implementation:** Test direct swapchain timestamps vs proven EGL/shared context or buffer interop; CPU reference. Verify APIs/fences; no presumed deterministic bridge.

**Verification:** VFX01/02 decoded identity and PTS under stalls, route-specific failure evidence; ADR only after real hardware.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B08-T02 — Rational Kotlin timebase and marker oracle

**Implementation:** Checked arithmetic, parity against Python; decode markers and independently demux PTS; validate associations and B-frame reordering, not sort away invalid samples.

**Verification:** 1000 cross-language vectors, 300 frame roundtrip each rate, explicit measured timescale tolerance.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B08-T03 — Backpressure and hardware certification

**Implementation:** Drain concurrently, cancellation at all phases, bounded waits and release; log device/driver/codec/thermal/memory.

**Verification:** Adreno/Mali fault injection, no partial files or leaked codecs.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B09-T01 — VFR source frame provider

**Implementation:** Probe metadata, seek previous sync, decode forward, hold-last, generation rejection; verify Media3 inspector compatibility.

**Verification:** VFX03/T06 VFR, B-frames, rotation, non-keyframe trim and corrupt tail.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B09-T02 — External texture and transform

**Implementation:** Verify actual Stream APIs and sync/transform ownership; apply crop/rotation once, prove minimal copying.

**Verification:** Border charts, codec padding, frame identity, physical GPU lifetime.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B09-T03 — Preview/export clock and HDR/trim

**Implementation:** Separate virtual export clock from real-time preview; verify HDR-to-SDR capabilities and graceful rejection; audio policy.

**Verification:** Trim bounds, HDR/unsupported codec, stable exported source identities.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B10-T01 — Deterministic timeline

**Implementation:** Integer time, typed tracks, interpolation/shortest-path SLERP, duplicate timestamp policy.

**Verification:** T08 property tests and repeated deterministic evaluation.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B10-T02 — Timeline authoring and playhead export

**Implementation:** Accessible keyframe editing and exact playhead still; video parity depends on actual B08/B11 evidence.

**Verification:** Scrubbing/keyframe tests and projected landmark comparison once video available.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B11-T01 — Codec profiles

**Implementation:** Query actual capability alignment/rates/bitrates, research optional Media3 CodecDB artifact/API before pin; no silent downgrade.

**Verification:** Mock matrices and real device capability probes.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B11-T02 — Video export jobs and transaction

**Implementation:** Freeze scene, verify foreground service rules by SDK, bounded cancellation/drain/storage, validated temp output and recover pending rows.

**Verification:** T07 cancel/kill/ENOSPC/EOS, real hardware export; no corrupt visible outputs.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B12-T01 — Motion sensor fusion

**Implementation:** Rotation vector fallback, remap display coordinates, recenter, time-based smoothing, user motion preference; verify platform API.

**Verification:** T09 synthetic and physical latency/jitter, absent-sensor fallback.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B12-T02 — Motion recording

**Implementation:** Explicit user record, sensor monotonic time mapping, resample and simplify quaternion tracks.

**Verification:** Deterministic replay independent of live sensor.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B13-T01 — Project index and atomic autosave

**Implementation:** Versioned canonical JSON, Room index if justified, transactional replacement and recovery; no raw URI serialization.

**Verification:** Roundtrip, crash injection and consistency reconciliation.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B13-T02 — Migration and relink

**Implementation:** Preserve source, unsupported versions read-only/error, relink missing media.

**Verification:** Golden versions/corruption/missing media, T11.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B13-T03 — Portable archive hardening

**Implementation:** Bound streaming extraction, reject traversal/backslashes/symlinks/duplicates, hash manifest and atomic staging.

**Verification:** Zip slip/bomb/tamper/entry limit and cleanup tests.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B14-T01 — Multi-device and picking

**Implementation:** Resource budget, verified View.pick signature, per-screen mapping, tap vs drag.

**Verification:** Selection, memory cap, preview/export parity.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B14-T02 — Text and sticker layers

**Implementation:** Licensed fonts, layout/scale and z-order, alpha and bounded textures.

**Verification:** Golden aspect and preview/still/video parity.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B15-T01 — Onboarding and accessibility

**Implementation:** Original synthetic demo, actionable errors, reduced motion, localizations; measured usability targets.

**Verification:** TalkBack/keyboard/font scale/contrast and user pilot.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B15-T02 — Release build and signing

**Implementation:** R8/JNI, native symbol provenance, release APK/AAB and split alignment, signed outputs with maintainer-held key.

**Verification:** Install signed release; native and export gates, 16K runtime and checksums.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B15-T03 — Final hardware/offline distribution

**Implementation:** T01–T12 evidence, physical Adreno/Mali/low-memory and offline, licenses, optional stores separate from free release.

**Verification:** No open P0/P1 release blockers, maintainer-approved tag and rollback.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### QA-T01 — Visual golden harness

**Implementation:** ROI and landmarks, calibrated color and alpha metrics, GPU-specific tolerance policy.

**Verification:** Diffs and negative fixtures, no brittle whole-image equality.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### QA-T02 — Adversarial input corpus

**Implementation:** Build reusable corrupt image/GLB/video/archive fixtures as feature handlers land; resource budgets and typed errors.

**Verification:** Red-first per parser; no JNI/OOM/crash on rejected corpus.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### QA-T03 — Performance protocol

**Implementation:** Warmup/repeated Perfetto, PSS/native/GPU/FD, thermal state; targets are hypotheses.

**Verification:** CSV and traces on actual reference devices, no inferred benchmarks.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### SEC-T01 — Supply chain and cache gate

**Implementation:** Pinned actions, verification/lock drift, selected runtime advisories and APK permission gate.

**Verification:** Tampered checksum and forbidden permission negative cases.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### SEC-T02 — Log redaction audit

**Implementation:** Synthetic identifiable URI/path sentinel tests; redact app logs without blindly scanning system unrelated lines.

**Verification:** Zero app-origin leaks; scoped log evidence.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### REL-T01 — Release gates and checkpoints

**Implementation:** M1–M6 evidence links, rollback and approval; never automatically sign/tag/merge.

**Verification:** Validate every gate, exact commit and artifact checksums.

**On failure:** Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

## Failure playbook

| Failure | First evidence | Action |
| --- | --- | --- |
| Compile/lint | exact compiler diagnostics, full lint report | fix verified cause; no global suppression |
| SDK/AAR | sdkmanager list/install and AAR metadata | compatible candidate; no AAR bypass |
| Dependency | selected graph, hashes, advisory IDs | investigate provenance and scope; no checksum retries |
| ELF/ZIP | per-library LOAD report and zipalign | upgrade/rebuild or fix packaging, recheck splits |
| Native/EGL | crash buffer, tombstone, owner-thread lifecycle | isolate reproducer, preserve fault evidence, no blind native retry |
| Host emulator | QEMU logs, KVM, shared libs, AVD path | one bounded retry only for verified infrastructure transient |
| Blank/UV/color | fresh hierarchy, each ROI capture, chart and timestamps | distinguish submit/present, verify actual orientation and color |
| Heap/FD/ANR | cycle traces, native heap/PSS/FD and GPU counters | identify trend after warmup, block release for unresolved leak |
| Codec | decoded markers, demux timestamps, drain/EOS trace | reject failing route, no tolerance inflation |
| Publish/storage | temp/pending record and validated file | cancel cleanly; document SAF partial-write limitations |
| Project/archive | staging and original hash | reject invalid input, preserve original |
| CI quota | actual billing/runner state | stop paid work, run deterministic local gates |

## Research queue

Search exact tagged Filament JNI native-window acquisition/release, Renderer.renderStandaloneView and readPixels signatures, Engine sharedContext and Stream APIs; inspect actual AAR and NDK binaries. Verify SDK37 runner installation and AGP/Gradle/Kotlin compatibility from official releases. Check Media3 CodecDB/RawAssetLoader/inspector-frame artifacts/minSdk and HDR capability. Verify Android 16KB docs, picker grants, PixelCopy, foreground service and scoped storage API variants. Do not treat search snippets as execution evidence.
