# Seven-ticket shipping track

Existing PR #8 is the integration branch; no diagnostic branches or roadmap expansion. Keep existing ticket IDs and regression gates. S1-S4 target v0.1 still studio; S5-S7 target v0.2 video studio. One cohesive batch per ticket, at most two CI fix-up commits before reporting the exact failure. Do not merge or tag without real release evidence.

| Ticket | Scope | Status |
| --- | --- | --- |
| S1 | B03-T03/B06-T01/B07-T01 look development: lens, clipping, async imported screen preparation, texture ownership, front/hero/rear evidence | Candidate |
| S2 | B03-T01/B13-T01/T02 durable media vault and atomic project store, recovery and rotation/process death | Pending S1 |
| S3 | B05-T03/B10-T02/B15-T01 original editor, stable preview/export framing, roll, visual timeline, accessible controls | Pending S2 |
| S4 | B04-T02/B07-T02/T03/B15-T02/T03 still output, JPEG, bounded polish, R8/signing/privacy/alignment and physical-device release | Pending S3 |
| S5 | B08-T01/T02/T03/B11-T01/T02 production Route A AVC with cancellation and staged publication | Pending S4 |
| S6 | B09-T01/T02/T03 VFR recording import, trim, texture and frame identity | Pending S5 |
| S7 | B08-T03/B15-T03 physical video certification and release | Pending S6 |

Baseline f8d4b2647f35159f41ef22cbe2e3c111b4ee1093: five fast workflows green; full API26/API36 native gate [47575956817](https://github.com/smresponsibilities/androidmocks/actions/runs/47575956817) passed both jobs. The baseline has not certified the S1 changes. API26 evidence contains 30-frame exact decoded CRC and PTS report and front-view phone/tablet editor screenshots, not rear-view or physical evidence.

S1 candidate preserves target-plane framing by scaling the 45-degree home distance exactly by tan(22.5 degrees)/tan(14 degrees); bounds are FOV-aware for legacy poses, max 3 m. Studio clipping uses camera-space origin depth plus conservative device radius and preserves the 8 m gradient plane. Focus CoC calibration is a candidate, not measured optical equivalence. 1536 px fitted textures use background FIFO bitmap ownership, stale-generation suppression, cached prepared bytes and capture gating; the native texture/material swap is still owner-thread only. Original glTF screen material is restored without reloading the model. Known-unbound staged resources may be retired on failure; uncertain native binding failure remains fatal. The encoder diagnostic marker path retains its original sampling and PTS ordering. Existing Studio test collects three additional real PNG renders (front, hero, rear), including alpha and variation assertions; no additional instrumentation suite. Local pure Kotlin compilation and 81 assertion harness passed; whitespace and shell syntax passed. Android compilation and native S1 evidence still required. No UI redesign, persistence, or production video work in S1.

S2: immutable hash-verified media, versioned manifests, per-project monotonic writes, crash-safe backup/recovery, serialized pin/GC and fail-closed enumeration. Never adopt unsafe sample GC or same-size-only deduplication. S3: original design and exact projection/crop correspondence, no removal of framing guard without replacement evidence. S4: still release must not wait for video, custom transparent blur, advanced codecs, multi-device or floor catcher; actual physical signoff is not replaceable by emulators. S5: keep setPresentationTime before beginFrame in pinned Filament 1.81.1; exact default PTS and actual container evidence before quantization tolerance. S6: validate actual Stream APIs, rotation, stride, HDR and duplicate timestamps. S7: switch to Route B only on measured Route A failure. See EXTERNAL_SOURCE_AUDIT.md for source reconciliation and safety constraints.

Rollback S1 as a single commit; no schema changes or dependencies. Do not mark S1 complete until fast/native checks and real visual artifacts are inspected.
