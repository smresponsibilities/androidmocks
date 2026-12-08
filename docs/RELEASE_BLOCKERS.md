# Public release blockers

Baseline cd8b5ce30ac4d870948906bf1046af45c41fd4c3, [Run 66](https://github.com/smresponsibilities/androidmocks/actions/runs/48058099670). No public release approval.

| Priority | Blocker | Acceptance | Owner |
| --- | --- | --- | --- |
| P0 | Physical GPU/codec and resource behavior | Real Adreno/Mali or documented supported matrix; offline still/video, resource and crash evidence; FD finding adjudicated | Maintainer + engineering |
| P0 | Dependency provenance | Complete selected runtime and build/test inventory, lock/provenance review and clean gates | Engineering |
| P0 | Stable signing and package identity | Maintainer-controlled permanent key; verified install/upgrade; release identity decision | Maintainer + engineering |
| P0 for Play | AAB/16KB splits | bundleRelease, bundletool split audit, actual 16KB device verification; current Play policy checked before submission | Engineering |
| P0 for video scope | Negotiated codec/HDR, storage faults, actual hardware | Output format gate, real codec corpus, full disk and cancellation, physical encode | Engineering + maintainer |
| P1 or P0 if offered | Batch stress | Ten images, cancel/rotate, exact counts, no pending rows or project mutation | Engineering |
| P1 | Visual/accessibility | Settled screenshots, tablet framing, rear shading, font200 navigation/toggle and native picker proof | Engineering |
| P1 for distribution | Legal/store metadata | License inventory/NOTICE, privacy URL and accurate data disclosures, current official channel rules | Engineering + maintainer |

Do not infer Play or F-Droid acceptance from the pasted external report. Verify requirements on official sources for chosen channel; F-Droid feasibility must be checked rather than categorically asserted. No paid accounts or release publication without authorization.

2026-12-08: candidate 9fdb0e370b2bb506c217c7db05c6f135b646e031 implements compressed-input and negotiated raw-decoder SDR validation; Run 67 (48066113464) fast build and API26 passed, API36 still running at audit. Do not infer still-photo P3/ICC/Ultra HDR completion or HEVC export/hardware acceptance. Next independently actionable packaging gate: EXTRA-T02/B15-T02/B15-T02-S01. Retain open/partial statuses until evidence. Physical, signing and dependency blockers remain unchanged.

Run 67 completed SUCCESS at 9fdb0e370b2bb506c217c7db05c6f135b646e031: fast and API26/API36 plus sideload signing all green. API36 job 147480864622 actual log: Studio 7/7, PixelCopy 7/7, production video 5/5, recording 3/3, signed R8 twice. FD growth diagnostic threshold 2 exceeded, remains unresolved. One-off preview artifact 16171792967.

Bundle packaging candidate 84753809759146ae748628178d2a8450cf226744 adds mandatory bundleRelease/config/actual split checks in existing fast build. Five isolated synthetic archive tests passed locally with alignment audit mocked; both exact remote Git blob hashes match host source. Actual Android AAB, generated split and native alignment result pending CI. No production key retained.

Run #69 at a4e44e5: actual default and universal split validation step passed; full workflow/native acceptance still in progress at audit. Source asset inventory was empty despite eight observed release assets (Run 68 job 147490415144). Added exact APK asset identity audit, negative inventory regression and source records; runtime Field Notes already has a tablet variant, visual quality still open. New check is staged without canceling Run 69; next full batch must execute it. Dependency notices, human rights confirmation, production signing and FD attribution remain open.

Staged subsequent Batch 1 corrections: move asset provenance audit after actual release assembly (previous candidate attempted to read the APK before creation); collect selected application/UTP graph and build classpath evidence with the exact existing remediation arguments; add optional fail-closed maintainer-controlled signing config, with no permanent key or secret in Git. All are unverified candidates until next full build. No dependency lock or verification metadata acceptance is inferred from graph collection; independent artifact checks, advisory review and local/CI graph parity remain required.

Release route selected: GitHub Releases first; no Play submission, permanent signing secret, or public release action inferred. Staged a consumer-UI R8 still export on API29+ (current matrix API36): exact control labels, 640px square transparent PNG, fresh Gallery file compared against pre-action inventory, decoded alpha/corner oracle and crash evidence. This is a candidate, not a passed native test. It covers actual readback/publication on minified release when verified; full project persistence, material mutation, AVC export and physical certification are separate gates.

Run 69 completed SUCCESS across fast build, API26, API36 and isolated signed preview. That certification applies only to a4e44e5. Subsequent candidates are not yet certified. Batch 2 expands sequential Gallery regression to ten items (five red and five green), preserving the single engine, unchanged project and exact visible file counts. The per-class FD gate now uses the validated 30-second tail. Batch 3 adds read-only offline diagnostics inside Projects, actual OS page size, FD/heap/storage snapshots, thermal status where available and advertised AVC profile counts; instrumented snapshot checks added to the existing studio journey. Configured OpenGL backend is not GPU identity or a completed export self-test. Real GPU identification, still/video/batch self-check UI, cancel/rotation, storage injection, texture upload and visual/accessibility verification remain open. No production publication or main merge.

Run 370 documentation failed because the staged APK inventory was incorrectly placed in the checked-in asset approval ledger, which requires actual checked-in files, exact hashes and approved redistribution. Corrected by separating the generated APK source inventory into config/release-asset-provenance.json and restoring the original empty checked-in approval ledger. No changes to check_docs.py or the approval gate. Run 70 remains active on the preceding SHA; next full run must exercise the corrected inventory path.
