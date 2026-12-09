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
| B03-T01 | P0 | partial | B02-T04, B01-T02 | Scoped photo ingress |
| B03-T02 | P0 | partial | B03-T01 | Bounded decode and EXIF/color |
| B03-T03 | P0 | partial | B03-T02, B02-T04 | Screen material/texture mapping |
| B04-T01 | P0 | partial | B03-T03 | Offscreen render target feasibility |
| B04-T02 | P0 | partial | B04-T01 | Readback/PNG color and lifetime |
| B04-T03 | P1 | partial | B04-T02 | Still framing and publish transaction |
| B05-T01 | P1 | partial | B01-T02 | Immutable domain reducer and undo |
| B05-T02 | P1 | partial | B05-T01 | Camera math |
| B05-T03 | P1 | partial | B05-T02, B02-T04 | Accessible Compose editor |
| B06-T01 | P1 | partial | B02-T05 | Original procedural device factory |
| B06-T02 | P1 | partial | B06-T01 | GLB validation and provenance |
| B07-T01 | P2 | partial | B06-T01 | Studio IBL and compression |
| B07-T02 | P2 | partial | B07-T01, B04-T02 | Shadows and screen color |
| B07-T03 | P2 | partial | B07-T02 | DOF, adaptive AA and background |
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

## Leaf-level audit intake (revision 2)

The supplied expanded review is normalized below. Parent tickets are completion gates; leaf tickets execute in topological order. The JSON ledger is authoritative for dependencies and current status. Previous inventory is retained as historical intake. Proposed numeric limits require calibration; a missing metric is not zero. FD trend is evidence of leakage, not proof of its specific native cause. SurfaceFlinger latency is optional diagnostic evidence, not universal presentation proof; PixelCopy must check current-generation pixels. SHA1 alone cannot establish SHA256 provenance and signatures require authenticated keys. No blanket Throwable catches. SAF publish explicitly non-atomic, with provider cleanup failure surfaced. Native camera cleanup verified against tagged sources; no redundant destroyEntity call. 24 packaged native library entries and both APK alignment checks passed in CI 47358276890; release bundle and real 16 KiB execution remain open.

### B01-T01 — Separate selected runtime/build/test inventory

#### B01-T01-S01 — Selected runtime inventory and packaged APK map

- Steps: Export exact selected configurations; cross-check archive native and DEX evidence; keep attribution unknown if not provable.
- Gate: Mock runtime vulnerable vs build-only graph; actual APK and selected graph archived.
- Depends: M0-T01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B01-T01-S02 — Complete independent artifact provenance

- Steps: Verify every artifact SHA256 against independently fetched canonical bytes or authenticated publisher digest; SHA1 alone and untrusted signature keys insufficient; missing evidence blocks clearance.
- Gate: Mismatch, missing checksum, untrusted key, unavailable canonical source and clean verified artifact fixtures.
- Depends: B01-T01-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B02-T02 — Native teardown and partial initialization

#### B02-T02-S01 — Verify tagged destruction semantics

- Steps: Inspect Engine.java, details/Engine.cpp, CameraManager.cpp, AssetLoader/ResourceLoader/UbershaderProvider and ModelViewer v1.75.0. Fresh camera owns its transform; existing destruction sequence valid; EntityManager.getEntityCount exists.
- Gate: Exact upstream blob hashes and source line references recorded.
- Depends: B02-T01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B02-T02-S02 — Fail-closed native session ownership

- Steps: Explicit initialization/ready/closing/closed/fatal state; null before destroy, preserve original failure, abort unsafe JNI sequence on teardown failure; no automatic replacement after uncertain cleanup. Test partial-init and close faults. Separate surface lifetime only after measured decision.
- Gate: Every successful allocation has a tested cleanup path, repeated close no-op, failed flush halts JNI, API26/36 smoke.
- Depends: B02-T02-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B02-T03 — Presentation readiness and viewport ROI

#### B02-T03-S01 — Generation-aware first buffer readiness

- Steps: Rename submit signal; instrument PixelCopy correct quadrants and time bounded observable buffer checks; investigate layer-specific SurfaceFlinger timestamps and distinguish stale/unavailable stats. No guaranteed latch from one vsync.
- Gate: Per-generation timestamps, correct pixel assertions, API26/36 display captures; record unavailable stats rather than false pass.
- Depends: B02-T02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B02-T04 — Demand rendering and pointer/camera persistence

#### B02-T04-S01 — On-demand frame scheduler

- Steps: Dirty generation, bounded retries for skipped beginFrame, suspend/resume invalidation; account for temporal convergence.
- Gate: Frame counters stop after settle, redraw on changes, no stale callbacks.
- Depends: B02-T03.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B02-T04-S02 — Pointer continuity and saved pose

- Steps: Active pointer ID handoff, cancel handling, finite bounded pose, save/restore on recreation.
- Gate: Multi-pointer regression, rotation restore and gesture pixel checks.
- Depends: B02-T04-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B02-T05 — Lifecycle/asset stress and hardware

#### B02-T05-S01 — Multi-layer telemetry

- Steps: FD, actual EntityManager.getEntityCount, native heap and PSS/graphics tracks with missing metrics explicit; post-warmup trend; no forced GC as sole leak proof.
- Gate: Synthetic +1 FD/cycle and increasing graphics memory reject; flat noisy baseline accepted with calibrated thresholds.
- Depends: B02-T04.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B02-T05-S02 — Emulator and physical stress

- Steps: 100 surface cycles and 50 asset cycles; collect FD, entities, native/PSS, EGL/GL/Gfx, DMA-BUF where supported; record driver/device and per-cycle timing.
- Gate: No crashes/ANR, no sustained resource leak, physical Adreno/Mali separate evidence.
- Depends: B02-T05-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B03-T01 — Scoped photo ingress

#### B03-T01-S01 — Scoped picker

- Steps: PickVisualMedia and API26 fallback verified; no broad permissions.
- Gate: Picker cancellation and fallback tests.
- Depends: B02-T04, B01-T02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B03-T01-S02 — Bounded hashed private copy

- Steps: Stream at most 50 MiB (proposed), validate supported signatures with bounded parser, stage/commit by hash, cleanup and redact.
- Gate: Oversize, empty, corrupt, duplicate and denied provider cases.
- Depends: B03-T01-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B03-T01-S03 — Provider and privacy tests

- Steps: Synthetic ContentProvider grants/stream failures and permission audit.
- Gate: Transient/persistable and fault cases green.
- Depends: B03-T01-S02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B03-T02 — Bounded decode and EXIF/color

#### B03-T02-S01 — Header and decode memory bounds

- Steps: Checked dimensions/pixel cap and total peak allocations; hardware limits from verified owner context.
- Gate: Bomb and truncated input rejected without OOM.
- Depends: B03-T01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B03-T02-S02 — Eight EXIF orientations

- Steps: Verify decoder applies orientation once, API26/27 explicit matrices tested.
- Gate: Eight asymmetric orientation charts; tolerances for lossy JPEG.
- Depends: B03-T02-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B03-T02-S03 — SDR color and HDR policy

- Steps: sRGB conversion and Gainmap detection; removing gainmap alone is not general HDR tone mapping.
- Gate: P3/ICC/alpha/Ultra HDR reference tests.
- Depends: B03-T02-S02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B03-T02-S04 — Decode adversarial corpus

- Steps: Generate licensed synthetic EXIF/ICC/bomb fixtures and verify bounded resources.
- Gate: All API-tier tests, no unsupported benchmark claim.
- Depends: B03-T02-S03.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B03-T03 — Screen material/texture mapping

#### B03-T03-S01 — Version-matched material compiler

- Steps: Verify matc provenance/ABI, unlit original material, calibrated tone mapping.
- Gate: Compile and load actual material; color chart.
- Depends: B03-T02, B02-T04.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B03-T03-S02 — Contain and cover UV math

- Steps: Pure Kotlin fit transform and finite crop controls.
- Gate: Aspect and corner coordinate properties.
- Depends: B03-T03-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B03-T03-S03 — GPU texture retirement

- Steps: Verify upload callback and mip/anisotropy support; fence/ordered lifetime, no arbitrary two-frame safety assumption.
- Gate: 50 swaps, no stale texture or leak.
- Depends: B03-T03-S02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B03-T03-S04 — Screen mapping acceptance

- Steps: Synthetic aspect, transparent and color markers.
- Gate: T01 actual pixels on emulator and hardware.
- Depends: B03-T03-S03.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B04-T01 — Offscreen render target feasibility

#### B04-T01-S01 — Standalone offscreen alpha spike

- Steps: Verify exact APIs and isolated scene/view; compare standalone and headless fallback.
- Gate: Real RGBA background/edge samples with postprocessing variants.
- Depends: B03-T03.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B04-T01-S02 — Shared camera projection

- Steps: Share mathematical framing between preview and output, compare normalized landmarks.
- Gate: Aspect and resolution parity.
- Depends: B04-T01-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B04-T01-S03 — Peak allocation estimator

- Steps: Checked dimensions, color/depth/MSAA/readback/encode budgets; hardware maxima and measured headroom.
- Gate: Overflow and oversize rejection.
- Depends: B04-T01-S02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B04-T02 — Readback/PNG color and lifetime

#### B04-T02-S01 — Async readback ownership

- Steps: Verify callback signatures/thread, retain direct buffers until completion; avoid waiting on callback owner thread.
- Gate: Cancel/failure and 20 readbacks.
- Depends: B04-T01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B04-T02-S02 — Row order and alpha conversion

- Steps: Empirical Y orientation and linear/display transfer; avoid Bitmap double-unpremultiply.
- Gate: Asymmetric chart and black/white edge composite.
- Depends: B04-T02-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B04-T02-S03 — PNG golden and resource gate

- Steps: Check alpha/fringes and measured resource trend.
- Gate: T05 and repeat exports.
- Depends: B04-T02-S02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B04-T03 — Still framing and publish transaction

#### B04-T03-S01 — Private verified temp output

- Steps: Encode and validate output integrity, not just header.
- Gate: Truncation and cancellation tests.
- Depends: B04-T02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B04-T03-S02 — MediaStore vs non-atomic SAF

- Steps: Pending row publication; provider cleanup attempt with cleanupIncomplete warning; journal pending resources.
- Gate: ENOSPC and provider deletion refusal.
- Depends: B04-T03-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B04-T03-S03 — Publish fault injection

- Steps: Cancellation, output validation, storage failures and process recovery.
- Gate: No silent partial output; explicit cleanup outcome.
- Depends: B04-T03-S02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B05-T01 — Immutable domain reducer and undo

#### B05-T01-S01 — Platform-independent scene types

- Steps: Immutable data and bounded finite values, original units.
- Gate: JVM and architecture tests.
- Depends: B01-T02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B05-T01-S02 — Coalesced undo and redo

- Steps: Bound count and memory, gesture transaction, cancel and redo policy.
- Gate: Random action sequences and history bounds.
- Depends: B05-T01-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B05-T02 — Camera math

#### B05-T02-S01 — Quaternion camera math

- Steps: Verify local/world multiplication convention, orbit/pan/dolly; finite normalized rotation.
- Gate: Projection and pole tests.
- Depends: B05-T01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B05-T02-S02 — Clipping and aspect

- Steps: Compute bounds in camera space, not just distance; verify extreme cases.
- Gate: No clipping in supported framing.
- Depends: B05-T02-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B05-T02-S03 — Math property tests

- Steps: Exact reset, rotation equivalence and extreme inputs.
- Gate: T02 JVM tests.
- Depends: B05-T02-S02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B05-T03 — Accessible Compose editor

#### B05-T03-S01 — Gesture arbitration

- Steps: Explicit pointers and tap vs orbit/pinch/pan.
- Gate: Multitouch and selection regression.
- Depends: B05-T02, B02-T04.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B05-T03-S02 — Stable Compose viewport and accessibility

- Steps: Retain identity, insets, 48dp targets and numeric controls.
- Gate: Font scale/rotation/TalkBack, no unwanted reallocation.
- Depends: B05-T03-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B06-T01 — Original procedural device factory

#### B06-T01-S01 — Parametric original mesh

- Steps: Rounded geometry and material slots, smooth normals and no copied CAD.
- Gate: Determinism and topology.
- Depends: B02-T05.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B06-T01-S02 — Screen/glass layering and UV

- Steps: Verified depth/precision/materials, no fixed separation guarantee.
- Gate: Depth and UV charts at varied pose.
- Depends: B06-T01-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B06-T01-S03 — Optional foldable model

- Steps: Capability-gated independent hinge/screen metadata; not MVP promise.
- Gate: Limits and independent screens.
- Depends: B06-T01-S02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B06-T01-S04 — Validator and turntable

- Steps: Khronos, deterministic hashes and actual front/rear/oblique render.
- Gate: Zero errors/warnings and visual review.
- Depends: B06-T01-S03.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B06-T02 — GLB validation and provenance

#### B06-T02-S01 — Bounded GLB parser

- Steps: Checked chunks/accessors/buffers/images/URI/extensions/counts and budgets before JNI.
- Gate: Malformed and overflow/fuzz fixtures.
- Depends: B06-T01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B06-T02-S02 — Provenance and adversarial tests

- Steps: Hash/rights manifest and negative corpus.
- Gate: No native invocation on rejection.
- Depends: B06-T02-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B07-T01 — Studio IBL and compression

#### B07-T01-S01 — Verify CC0 HDRIs

- Steps: Individual rights, source and output hashes.
- Gate: License manifest check.
- Depends: B06-T01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B07-T01-S02 — Bake and load IBL

- Steps: Tagged cmgen/KTX signatures and measured size/quality, no arbitrary 512KB promise.
- Gate: Real load and rotation highlights.
- Depends: B07-T01-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B07-T01-S03 — PBR material controls

- Steps: Original metallic/glass presets and adjustable reflections.
- Gate: Visual and color fidelity comparisons.
- Depends: B07-T01-S02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B07-T02 — Shadows and screen color

#### B07-T02-S01 — Transparent contact shadow

- Steps: Verify actual material and shadow API; alpha composition.
- Gate: Transparent unshadowed pixels and grounded shadow.
- Depends: B07-T01, B04-T02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B07-T02-S02 — Color pipeline calibration

- Steps: Measure tone map effects, verify supported bypass/composite alternative; no presumed invertibility.
- Gate: 24-patch chart, calibrated tolerance.
- Depends: B07-T02-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B07-T03 — DOF, adaptive AA and background

#### B07-T03-S01 — Focus and DOF

- Steps: Verify tagged camera/DOF parameters and focus distance.
- Gate: Sharpness fixture and real GPU performance.
- Depends: B07-T02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B07-T03-S02 — Adaptive AA tiers

- Steps: Measure FXAA/TAA/MSAA availability and memory; no forced unsupported combination.
- Gate: Quality/performance comparison.
- Depends: B07-T03-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B07-T03-S03 — Local palette/backgrounds

- Steps: Deterministic bounded palette extraction and gradients/images.
- Gate: Synthetic palette and contrast tests.
- Depends: B07-T03-S02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B08-T01 — GPU-to-codec feasibility

#### B08-T01-S01 — Verify exact GPU interop APIs

- Steps: Tagged Engine/Texture/Renderer/Stream and Android EGL APIs; do not assume shared context or imported texture support.
- Gate: API matrix, source paths and actual compile probe.
- Depends: B02-T05, B04-T01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B08-T01-S02 — Encoder drain and mux state machine

- Steps: Surface codec capability, concurrent drain, EOS and output format, cancellation.
- Gate: Backpressure/fault tests and raw PTS trace.
- Depends: B08-T01-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B08-T01-S03 — Direct swapchain timestamp spike

- Steps: Separate monotonic render time from media PTS; test presentation time semantics and stalls.
- Gate: VFX01/02 actual decoded markers and PTS.
- Depends: B08-T01-S02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B08-T01-S04 — Explicit EGL bridge alternatives

- Steps: Prove sharing and fences or producer-consumer generation and buffer ownership; one frame in flight where needed.
- Gate: VFX01/02 on physical devices.
- Depends: B08-T01-S03.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B08-T01-S05 — CPU diagnostic and ADR

- Steps: Readback reference with verified YUV/codec support; choose route only from hardware results.
- Gate: Independent oracle and documented failed routes.
- Depends: B08-T01-S04.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B08-T02 — Rational Kotlin timebase and marker oracle

#### B08-T02-S01 — Checked rational timebase

- Steps: Kotlin exact arithmetic and Python contract parity including bounds.
- Gate: 1000 vectors and overflow rejection.
- Depends: B08-T01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B08-T02-S02 — Hardware marker oracle

- Steps: CRC visual marker, decode independent pixels and demux PTS, preserve raw order and reject duplicates before sorting.
- Gate: 300 frames each rational rate.
- Depends: B08-T02-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B08-T02-S03 — Measured container timescale

- Steps: Parse actual MP4 timescale, derive tolerance from observed quantization.
- Gate: No arbitrary tolerance expansion.
- Depends: B08-T02-S02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B08-T03 — Backpressure and hardware certification

#### B08-T03-S01 — Codec fault suite

- Steps: Cancel and inject failure across drain/EOS/storage; verify bounded cleanup.
- Gate: Ten repetitions and no partial output.
- Depends: B08-T02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B08-T03-S02 — Physical GPU codec certification

- Steps: Adreno/Mali device/driver/codec/thermal and resource evidence.
- Gate: VFX06 actual hardware.
- Depends: B08-T03-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B09-T01 — VFR source frame provider

#### B09-T01-S01 — Metadata and VFR sample index

- Steps: Preserve decode/presentation distinctions; B-frame timestamps may be nonmonotonic in decode order.
- Gate: Valid B-frames and corrupt track cases.
- Depends: B08-T02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B09-T01-S02 — Deterministic hold-last provider

- Steps: Seek previous sync and decode forward, generation and frame-latch ownership; avoid stale callback assumptions.
- Gate: Source marker identity and bounded seek.
- Depends: B09-T01-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B09-T01-S03 — VFR trim corpus

- Steps: Irregular timestamps, non-keyframe trim, rotation and truncated tail.
- Gate: VFX03 Python oracle.
- Depends: B09-T01-S02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B09-T02 — External texture and transform

#### B09-T02-S01 — Stream ownership spike

- Steps: Verify NATIVE/ACQUIRED tagged APIs, supported buffers and release callbacks.
- Gate: No torn/stale frames or unverified zero-copy promise.
- Depends: B09-T01, B03-T03.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B09-T02-S02 — External UV transforms

- Steps: Empirical crop/rotation/fit composition exactly once.
- Gate: Corner markers and actual transform matrix.
- Depends: B09-T02-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B09-T02-S03 — Codec crop test

- Steps: Use genuinely nonaligned encoded dimensions and actual crop metadata; 1920 is divisible by 16.
- Gate: Visible border, no padding or double rotation.
- Depends: B09-T02-S02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B09-T03 — Preview/export clock and HDR/trim

#### B09-T03-S01 — Preview vs virtual export and HDR

- Steps: Separate clocks, verify SDR tone-map capability or reject clearly.
- Gate: Stall-independent export and unsupported HDR case.
- Depends: B09-T02, B05-T03.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B09-T03-S02 — Trim UI and thumbnails

- Steps: Verify Media3 artifact/minSdk, bounded thumbnail work and accessible numeric fields.
- Gate: Exclusive trim bounds and seek cancellation.
- Depends: B09-T03-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B10-T01 — Deterministic timeline

#### B10-T01-S01 — Typed integer-time tracks

- Steps: Define duplicate/cut policy and interpolation contracts.
- Gate: Schema invariants.
- Depends: B05-T02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B10-T01-S02 — SLERP and Bezier evaluator

- Steps: Bounded solver with measured error, shortest path and normalized output.
- Gate: Steep curve, sign equivalence, cut endpoints.
- Depends: B10-T01-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B10-T01-S03 — Determinism tests

- Steps: Repeat evaluation, reverse seek, hold and endpoints.
- Gate: T08 property tests.
- Depends: B10-T01-S02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B10-T02 — Timeline authoring and playhead export

#### B10-T02-S01 — Timeline authoring

- Steps: Keyframe UI and accessible timecode steps.
- Gate: Editing and preset append.
- Depends: B10-T01, B05-T03, B04-T03.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B10-T02-S02 — Still/video parity

- Steps: Freeze same evaluation timestamp; compare actual decoded video when B11 available.
- Gate: Landmark parity, video dependency remains explicit.
- Depends: B10-T02-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B11-T01 — Codec profiles

#### B11-T01-S01 — Codec capability negotiation

- Steps: Actual size/rate/alignment/profile; optional CodecDB only after artifact evidence.
- Gate: No silent downgrade.
- Depends: B08-T03, B09-T03, B10-T01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B11-T01-S02 — Capability probe matrix

- Steps: Mock plus physical device reports.
- Gate: Supported presets and configure failure.
- Depends: B11-T01-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B11-T02 — Video export jobs and transaction

#### B11-T02-S01 — Frozen job and foreground execution

- Steps: Verify API-specific service restrictions, storage and thermal, explicit cancellation.
- Gate: Lifecycle and foreground permission tests.
- Depends: B11-T01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B11-T02-S02 — Export transaction and recovery

- Steps: Validated MP4; pending row journal and SAF cleanup warning, orphan reaper.
- Gate: Process-death and provider faults.
- Depends: B11-T02-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B11-T02-S03 — End-to-end export stress

- Steps: Cancel, storage full, process kill and EOS.
- Gate: T07 hardware evidence.
- Depends: B11-T02-S02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B12-T01 — Motion sensor fusion

#### B12-T01-S01 — Lifecycle sensor adapter

- Steps: Register only while resumed, verify rotation vector fallback and display remap.
- Gate: Absent sensor and rotation tests.
- Depends: B10-T01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B12-T01-S02 — Motion pose filtering

- Steps: Quaternion convention, time-based smoothing and reduced-motion policy.
- Gate: Synthetic jitter and physical latency.
- Depends: B12-T01-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B12-T02 — Motion recording

#### B12-T02-S01 — Explicit recording and replay

- Steps: Monotonic time mapping, simplification and frozen export isolation.
- Gate: Deterministic replay.
- Depends: B12-T01, B10-T02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B13-T01 — Project index and atomic autosave

#### B13-T01-S01 — Project index

- Steps: Room metadata if justified, reconcile disk source of truth.
- Gate: Index consistency.
- Depends: B05-T01, B10-T01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B13-T01-S02 — Canonical scene and atomic storage

- Steps: Checked serialization, backup and filesystem atomic move support; recover on failure.
- Gate: Crash injection and roundtrip.
- Depends: B13-T01-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B13-T02 — Migration and relink

#### B13-T02-S01 — Version migration and relink

- Steps: Read-only future version and preserve original; missing media relink.
- Gate: Golden schema and corruption cases.
- Depends: B13-T01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B13-T03 — Portable archive hardening

#### B13-T03-S01 — Bounded archive transaction

- Steps: Streaming caps, duplicate/path/symlink validation and hash manifest.
- Gate: Zip slip/bomb/tamper and no staged leftovers.
- Depends: B13-T02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B14-T01 — Multi-device and picking

#### B14-T01-S01 — Multi-device scene budget

- Steps: Stable node/media refs and measured GPU constraints.
- Gate: Memory guard and independent screens.
- Depends: B06-T01, B10-T01, B03-T03.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B14-T01-S02 — Picking and gesture disambiguation

- Steps: Verify View.pick callback and coordinate transform.
- Gate: Tap vs orbit and stale result.
- Depends: B14-T01-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B14-T02 — Text and sticker layers

#### B14-T02-S01 — Licensed text/sticker renderer

- Steps: Shared layout and alpha, fonts with provenance.
- Gate: Preview/PNG/MP4 parity.
- Depends: B14-T01, B04-T03.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B15-T01 — Onboarding and accessibility

#### B15-T01-S01 — Onboarding and accessibility

- Steps: Synthetic skippable demo, errors and reduced motion.
- Gate: TalkBack/font scale/keyboard and usability pilot.
- Depends: B07-T03, B11-T02, B13-T02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B15-T02 — Release build and signing

#### B15-T02-S01 — R8 and signed binary gates

- Steps: Targeted JNI keep rules, actual symbol availability, signed APK/AAB and split checks.
- Gate: 16K device, packaged permissions, release checksum.
- Depends: EXTRA-T02, B01-T02.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

#### B15-T02-S02 — Minified release execution

- Steps: Run actual export and smoke on release builds.
- Gate: No stripped JNI, hardware tests.
- Depends: B15-T02-S01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

### B15-T03 — Final hardware/offline distribution

#### B15-T03-S01 — Final physical/offline release matrix

- Steps: Physical GPU/low memory, privacy, license notice and explicit maintainer approval.
- Gate: T01–T12 evidence, no automatic tag.
- Depends: B15-T01, B15-T02, B12-T02, B14-T02, B13-T03, SEC-T01, SEC-T02, QA-T01, QA-T02, QA-T03, REL-T01.
- Failure: Preserve exact head and logs; isolate actual failed gate; red-first regression; no blind retries or weakened checks; rollback bounded change; report blocked.

## Verified checkpoint: native ownership

Exact head 4df7df79 passed [Android matrix 47364657671](https://github.com/smresponsibilities/androidmocks/actions/runs/47364657671) including target JVM ownership tests, strict lint, both native screenshot smoke jobs, four first-attempt captures, and binary alignment. B02-T02 and B02-T02-S02 completed at emulator/JVM scope; native hardware stress remains B02-T05. PixelCopy experiment 9255d815 is partial until actual instrumentation passes; no display presentation guarantee inferred from buffer copies. The JSON ledger is authoritative.

## Handoff checkpoint — scheduler regression

See [HANDOFF](HANDOFF.md) for exact refs, failure archive hash and next execution steps. PixelCopy passed at 9255d815; demand scheduler fd661924 passed API26 but API36 failed after exhausting 120 attempts; camera candidate stays isolated. Host telemetry parser passes synthetic tests only. JSON ledger updated to reflect partial status.

## Verified checkpoint — FD attribution and platform camera

See [HANDOFF](HANDOFF.md) and the authoritative JSON ledger. API26/36 each passed six instrumentation tests at 4ba984a, including rotation and multi-pointer dispatch. Both independently checksum-verified telemetry archives report persistent fixture FD growth despite flat collector control. SDK37/AAR compatibility probe runs only on isolated audit branch. Stress and physical gates remain blocked; no leak clearance.

## Competitive parity refinement — 2026-12-06

See [PoseKit parity audit](POSEKIT_PARITY.md) and authoritative JSON ledger. 33 existing tickets updated with concrete scope and acceptance gates; no new IDs, dependencies or automatic closures. Historical inventory/evidence retained. Prioritize timeline/encoder/media path before optional floor catcher and high-end polish. Combined native gate https://github.com/smresponsibilities/androidmocks/actions/runs/47563719766: in progress at audit; no success claim. DOF candidate aa04028 is not certified. Physical and dependency gates unchanged.

## Post-Wave 3 evidence checkpoint — 2026-12-08

| Scope | Verified-done | Partial | Open | Blocked |
| --- | ---: | ---: | ---: | ---: |
| Principal | 2 | 38 | 8 | 2 |
| Leaf | 4 | 60 | 26 | 2 |
| All | 6 | 98 | 34 | 4 |
Authoritative JSON includes a per-ticket postWave3Audit field. Historical tables above describe their original checkpoint; consult current JSON for status. See [independent audit](POST_WAVE_3_AUDIT.md). No new verified-done claims. No physical signoff.

## Release-hardening execution order — 2026-12-08

Run 66 remains the reference, not release certification. First independent code ticket: B03-T02-S03 / B09-T03-S01 / B11-T01-S01 — validate negotiated decoder SDR/profile metadata on output-format change and on each decoded buffer; distinguish compressed input from raw output; retain strict 8-bit YUV image admission. Add adversarial format assertions to existing native recording suite. Next: AAB/split alignment and license/provenance closure; B08-T03-S01 storage and journal failure injection; C2 ten-image cancellation/rotation; B4 texture reuse only after ownership and profiling evidence; settled visual/accessibility tests. FD growth remains suspected and requires matched controls and physical evidence, not a threshold change. No ticket promoted without actual tests and dependency acceptance. Work on a bounded candidate branch; no main mutation, merge, tag, paid service or production signing.

## Remaining-gate triage — 2026-12-08

All 98 partial tickets now carry a first-action `remainingGate` in the authoritative JSON ledger. Counts: 86 CODE_REQUIRED, 2 EMULATOR_PENDING, 10 PHYSICAL_HARDWARE_ONLY, 0 USER_DECISION_ONLY. This is conservative evidence triage, not certification: CODE_REQUIRED also includes missing automated acceptance evidence; hardware-only is limited to audited remaining physical checks, still subject to dependencies. Signing and release channel remain user decisions, but no partial ticket has been shown to have only that decision left. No ticket status, acceptance criterion or dependency changed. Deferred B12, B13 portable archives and B14 remain outside initial release scope; do not equate all-ledger CODE_REQUIRED with release-only work.

Run #68 at b56e35ab failed in the bundle config parser after actual AAB creation and successful APK alignment/lint. Bundletool printed JSON with enabled=true and PAGE_ALIGNMENT_16K; the previous text grep rejected the quoted JSON. Candidate a4e44e5 validates the structured config and both default and universal split sets with existing payload/ELF/ZIP checks and adds negative tests. [Run #69](https://github.com/smresponsibilities/androidmocks/actions/runs/48071451014) is in progress at this checkpoint. No AAB split certification, native FD clearance, or Batch 2 start inferred. Next: finish Batch 1 dependency locks, R8 behavior parity, licenses and signing configuration; then Batch 2 FD controls, storage/ten-image stress, recording corpus and persistent texture; Batch 3 visual/accessibility and offline diagnostic self-check. No additional native CI triggered for this docs-only triage.

## Current execution checkpoint — Run 76 (2026-12-08)

Source tested: `321d36ae9b49b393881d31bcb59239cb5166caeb`. [Run 76](https://github.com/smresponsibilities/androidmocks/actions/runs/48110683077): mandatory host preflight job 147634543951 passed 149 host tests and seven renderer host tests, docs/links, shell syntax, deterministic high-only generation twice and simulated ZIP asset verification. [Docs 376](https://github.com/smresponsibilities/androidmocks/actions/runs/48110682790) and [B06 40](https://github.com/smresponsibilities/androidmocks/actions/runs/48110683233) passed, including Khronos validation of all nine GLBs. Android build was running when recorded. Simulated packaging and controls are not actual APK/runtime results.

Run 74: fast build and API26 native passed on 00a0abe, API36 cancelled during regional apt downloads, not an app failure. Run 75: three workflows failed the same obsolete 0.080mm recess assertion after intentional 0.235mm geometry. Run 76 corrected that exact test and added all-LOD assertions. No physical signoff. Formal ledger remains 6 verified-done, 98 partial, 34 open, 4 blocked; first-action triage remains 86 CODE_REQUIRED, 2 EMULATOR_PENDING, 10 PHYSICAL_HARDWARE_ONLY. Original acceptance and historical evidence retained.

### Next work, ordered by release value

| Order | Work | Exact exit gate |
| --- | --- | --- |
| 1 | Finish Run 76 on exact tested commit | Strict build/lint, real AAB/splits, forced strict lock replay, both native APIs, real minified Gallery export and sideload artifact; fix first actual failing step |
| 2 | Review P0 native visual evidence | Old/new same-scene exports, at least 7% larger alpha silhouette with margin, all three rear renders, no-scroll Save/Gallery 48dp targets; inspect real output, not mockups |
| 3 | Batch 1 trust and distribution | Independently authenticate generated checksums, reconcile default/B05/UTP graphs, lock adoption only after review; license/NOTICE, signing and 16KB real-device gate |
| 4 | Batch 2 correctness | Retained rotation/cancel with exact 10/4 publications, zero orphan rows, ENOSPC journal and muxer faults, EXIF/P3/oversize/corrupt and SDR/HEVC/HDR rejection corpus, same-engine still/video FD attribution |
| 5 | Batch 3 offline diagnostic and accessibility | Actual GL identity/MSAA/HALF evidence, one-tap 10 stills and 90-frame FHD AVC on hardware, timing/PSS/thermal/FD, true split-screen, TalkBack and 200% layout |
| 6 | Physical and competitive acceptance | Named Adreno/Mali/16KB device checks; same source, output size, pose/footprint in installed PoseKit and AndroidMocks, blinded exports and independent scores; no invented parity |
| 7 | Release decision | Exact tested preview APK/AAB with hashes, explicit maintainer approval before public release/merge/tag |

Do not start B12 motion sensors, B13 portable archive, B14 multi-device/text/stickers, HDR/4K/HEVC alpha or other expansion before initial scope is usable. No changes to original dependencies or ticket statuses merely because a candidate exists. Do not launch redundant native CI while an exact candidate is still executing; stage independent verified fixes or documentation with skip CI.

## Run 76 follow-up / Run 77 — 2026-12-08

Run 76 completed: host preflight, fast build and API26 green; API36 job 147645990799 Studio 8/9 failed on compact Actions/Video navigation, not a proven native crash. API36 font200, minified 640px transparent Gallery PNG and >=48dp no-scroll footer passed. Both native archives independently SHA256 verified and inspected; default silhouette height +15.37% (API26), +15.33% (API36), no clipping. Landscape tablet footprint, rear highlight quality and large-font inspector remain open. Test-only fix [f29109a](https://github.com/smresponsibilities/androidmocks/commit/f29109a4341c225f5de590c73b13d24365e96b29) triggers [Run 77](https://github.com/smresponsibilities/androidmocks/actions/runs/48120689862), host preflight passed, Android build in progress. Next: complete native matrix and preview gate before visual expansion. See POSEKIT_PARITY.md and RELEASE_BLOCKERS.md for precise evidence. No changes to ticket states, dependencies, counts, physical/signing gate or release scope.

## 2026-12-09 visual-first execution overlay
[Independent graphics and product audit](GRAPHICS_PRODUCT_AUDIT_2026-12-09.md) V0–V7 schedules existing work around native sharpness, Paper, authored flagship, studio lighting and owner acceptance before catalog/advanced formats. All 142 canonical ticket IDs, machine-readable states and physical/release gates remain unchanged; overlay is not a new completion percentage.
