# AndroidMocks continuation checkpoint — 2026-12-04

Resume, do not restart. Repository smresponsibilities/androidmocks (public). No merge, paid services, force push, main mutation, release/tag, test weakening or competitor asset copying without explicit authorization. Existing roadmap has 50 principal + 92 leaf tickets; read AGENTS.md and docs/master-roadmap.json on docs/executable-master-roadmap. User expects actual work, verified evidence, not repeated planning.

## Exact references verified this session

- main 4daa8a4a04b10ebe462842f0e45587d75cce98b9
- PR1 docs research 2315c2ff93784e32609909d55a6ec86b9c903bd2
- PR2 draft foundation feat/b01-android-foundation 97082ba9b4a6a0aa924119d4df30a17e96649dd0
- PR3 original GLB dc4cee69f532ec7195aecc033b0484d11eb16b7b
- PR4 video oracle ad4b708ec35dec57416b861ef4050994e1963722
- PR6 draft feat/b02-filament-viewport fd661924bb60e85b5543fb4e2c9980f7479c1271; stacked on PR2; includes PR3 fixture. Latest FULLY green head 9255d81564c069917357a338656bb1d00fd65215 (run 47365720279).
- PR7 draft docs/executable-master-roadmap: preceding green head 8becf5804772a0c2443de73508f624b2bce9026a (run 47366024582). This checkpoint commit updates ledger and handoff; fetch actual new HEAD and check docs CI.
- Camera candidate test/b02-fixture-pose 46292fb828adb0906e135b6dfe204f520ab366a6, child of failed scheduler commit fd661924. DO NOT fast-forward PR6 until scheduler repair passes; reapply camera-only diff to verified repaired head with expected SHA, then test. No duplicate PR needed.
- Host telemetry audit/b02-resource-telemetry 5226d25220c3d7d76b9514131782e0cc821127a4; run 47366323095 passed 27 tests. Files scripts/parse_meminfo_slope.py, tests/test_meminfo_slope.py, docs/RESOURCE_TELEMETRY.md. Merge only additive files into renderer when appropriate, not stale full tree.
- Dependency audit audit/b01-dependency-evidence d8a09d9fe26d7c410240378dc2bdee963d316015, issue #5. Run 47340256060: strict assembly/JVM/scan succeeded, lint failed three version-freshness findings; 446 coordinates, 21 matches, not security clearance. Artifact 15844138936. Old audit 399 coordinates/17 matches; no matching artifact names in reported runtime graphs, not APK proof. No reviewed lockfile acceptance.
- All six PRs remain open/unmerged at checkpoint.

## Current blocker, exact evidence

Run 47367119415 at fd661924: documentation/glTF success; API26 job 145159815405 success (2 instrumentation tests, screenshots, crash checks); API36 job 145159816388 failed in Install and launch twice. Build/unit/lint, native ELF and APK ZIP alignment passed before failure. API36 first viewport entry never reached valid ready hierarchy; actual failure is in the downloaded diagnostic archive 15859125119, SHA256 2d3cdf6875708876f48fec1ac1fca97fbf427b636b57b473d01d1f4344c68029 (independently verified). Live logcat: 15:42:47.866 Submitted original GLB fixture frame; 15:42:50.869 IllegalStateException: Static fixture did not finish redraw within 120 frame attempts (DemandFrameBudget.kt:34, FixtureViewport.kt:60). Last hierarchy says 3D rendering unavailable. No proof of native crash. API36 did not execute instrumentation. API26 initial display capture needed a retry. No full matrix pass. Artifact link https://github.com/smresponsibilities/androidmocks/actions/runs/47367119415/artifacts/15859125119

Source investigation: tagged Filament v1.75.0 filament/src/details/Renderer.cpp shouldRenderFrame checks FrameSkipper and optional BufferStuffingDetector; beginFrame false runs engine.flush and marks skip. filament/src/FrameSkipper.cpp checks fence status and can reject frames. Actual source read, but failure cannot be attributed uniquely to either gate. Four accepted frames per invalidation was an experimental policy, not a measured convergence requirement. Do not blindly increase 120 attempts or force beginFrame false submissions. Next: instrument per-generation accepted/skipped counts, monotonic elapsed time, lifecycle/surface readiness and last progress; evaluate a static one-required-frame plus optional bounded settle policy or documented paced retry only with falsifiable pixel and wake tests. Confirm correct changed pixels/geometry for zoom/reset, not just unchanged four quadrants. Preserve actual screenshot/PixelCopy/crash gates, ensure no stale data, bounded failures, no continuously rendering idle. Consider reverting only scheduler commit if a reliable baseline is necessary, no force push. Check tagged APIs and log before choosing patch; if unable to prove repair, report blocked.

## Completed evidence and remaining scope

- B02-T01 native Java/native crash detection + ROI validated (e5931483, run 47356405043).
- EXTRA-T02 actual debug and unsigned release APK, 24 native entries across four ABIs, both ELF/ZIP gates passed (008de6e, run 47358276890); AAB, splits, physical 16KiB runtime remain open.
- B02-T02-S01 tagged v1.75.0 source verifies camera transform cleanup and EntityManager.getEntityCount; no duplicate destroyEntity needed. B02-T02-S02 lifetime tests and API26/36 smoke passed at 4df7df79, run 47364657671.
- B02-T03-S01 PixelCopy before/after Activity recreation passed both APIs at 9255d815. Actual display capture needed retries; submitted frame != compositor presentation. No strict first-display proof.
- B02-T04-S01 scheduler currently failing API36 as above.
- B02-T04-S02 local standalone exact FixturePose.kt blob f9c873c4cb95596a93ace3d8859f178e74ffc94f checked using Kotlin 1.9.0/JRE21: pointer handoff/cancel and 10,000 seeded random orbit/zoom/restore sequences passed, invalid finite values rejected. This is not target Kotlin2.1.21/JUnit/Android verification.
- B02-T05-S01 host analyzer only; actual FD/entity/native/PSS/graphics measurement pending. B02-T05-S02 100 surface/50 asset cycles, physical Adreno/Mali not executed.
- PR4 software video 13 tests and 120 FFmpeg decoded markers at 30/1 and 30000/1001, not hardware codec proof.
- SDK36 min26, AGP8.9.2, Gradle8.11.1, Kotlin2.1.21, JDK17. Filament1.75.0 pinned because 1.81.0 AAR required SDK37 unavailable on earlier runner. swangle ANGLE/SwiftShader, libpulse0 and Pillow, explicit AVD/KVM and bounded ADB. Newer SDK/toolchain/Filament availability must be rechecked with official sources and actual install before adoption.

## Next execution order

1. Fetch PR6 and PR7 actual heads, exact workflow/job logs and latest artifacts. Confirm checkpoint, preserve branch protection/no merges. Read current source at exact SHA, not historical assumptions.
2. B02-T04-S01 repair: reproduce budget exhaustion via deterministic scheduler tests, diagnose source and actual failure, implement measured bounded fix, test locally and target CI. Keep previous green baseline accessible. Do not label verified until both matrix jobs + two instrumentation tests + docs/glTF pass.
3. Reapply camera-only diff from 46292fb on repaired head, verify state/gesture/redraw and recreation with 3 instrumentation tests, all gates. No pinch/pan or full production editor claim.
4. Add real device telemetry and stress harness (B02-T05-S01/S02), independent FD/entity/graphics/PSS measurements with warmup, calibrated thresholds and missing metrics explicit. Monitor actual FD trend; cannot attribute slope alone to upstream ANativeWindow bug. Compare exact upstream versions, optional SDK37 isolated preflight, no AAR bypass.
5. Independent B01-T01/S01/S02 selected dependency scope, actual APK mapping and independent 100% provenance review, then reviewed locks and strict builds. No advisory clearance by spot checks.
6. Update JSON ledger and docs after verified evidence. Continue next unblocked tickets B03/B04/B05; real physical device gates remain blockers for certification, not reason to stop all independent work.

## Tooling handoff

Discover exact GitHub connector actions via functions.exec ALL_TOOLS. get_pr_info({repository_full_name,pr_number}); fetch_commit_workflow_runs({repo_full_name,commit_sha,event:"pull_request" or "push"}); fetch_workflow_run_jobs({repo_full_name,run_id}); fetch_workflow_job_logs({repo_full_name,job_id}); fetch_file({repository_full_name,path,ref}). Results .result; fetch_file content/sha. For atomic multi-file commit fetch exact git commit tree via mcp__GitHub__fetch URL https://api.github.com/repos/smresponsibilities/androidmocks/git/commits/<head>, parse .result.content.tree.sha; create_tree, create_commit(parent_sha), update_ref(expected_sha,force:false). Never guess tree hashes. Artifact download via fetch_workflow_run_artifacts/download_workflow_artifact then verify actual ZIP digest with container, inspect live-logcat/hierarchy/crash data. Tool results may be partial; do not invent. No local Git credentials assumed.

User wants ongoing real development: each continuation should perform a useful bounded action, inspect actual failures, report exact links/status, no idle status-only loops. If CI ongoing, do independent bounded local or documentation work without interrupting it. No background promises. Do not repeatedly trigger costly builds speculatively.

## Scheduler correction checkpoint (later 2026-12-04)

PR6 now points to c3ac0fb216418cf0fc2fb052599f4e14523cc9ff, parent fd661924. Do not use the historical failing head above as the current branch. PR7 previous exact head 9892f50cb5a847ed91f11c970aba89d09c8cd38f. Main independently unchanged. Prior failed run and diagnostic artifact retained. New commit uses one accepted static submission, no optional settling, respects false beginFrame, retains 120 attempt limit and adds monotonic 3s bound. Generation diagnostics and independent zoom/reset centroid separation assertions added. Local Kotlin 1.9.0/JRE21 standalone 10,000 seeded sequences and bound/cancellation checks passed; exact scheduler blob e55589c25732ac4eee4914db7593ae1afcb9a4e1 verified remotely. No Android SDK/KVM or target compiler available locally. Workflow snapshot: Android foundation 47369460599: in_progress; glTF fixture validation 47369460620: success; Documentation 47369460615: success. Keep B02-T04-S01 partial until exact matrix and actual screenshots/PixelCopy pass. No manual retry. Next inspect those runs, then reapply camera-only candidate if green.

## Verified scheduler and camera integration checkpoint

PR6 head 0b5abc52a5e011e0639c481d2bfa5ff5b965b395 (parent c3ac0fb216418cf0fc2fb052599f4e14523cc9ff). B02-T04-S01 verified-done at the static fixture emulator scope: run 47369460599 both API jobs passed, 2 instrumentation tests each, actual screenshot color regions, idle and zoom/reset geometry, APK alignment and build/lint/unit. Docs 47369460615 and glTF 47369460620 passed. API26 artifact 15859255545 digest 00baf6bcf2aaa86798deb1a3d89f9d4ec73d13e1d9a8d24ac48b241c296ade08; API36 artifact 15859126881 digest f4adc5751c6fbcc1767afc9cc76364a3f0cd3dd032b2f3270a7c4b88911feb14 (GitHub metadata, not independent download verification in this turn). Camera-only patch integrated, scheduler source blob identical e55589c25732ac4eee4914db7593ae1afcb9a4e1; pose blob f9c873c4cb95596a93ace3d8859f178e74ffc94f. Camera CI snapshot 47370934539: in_progress; 47370934552: success; 47370934529: success. Next verify 3 instrumentation tests per API; no asset reload or telemetry integration until this gate. Main and PR merge state unchanged; physical devices remain open.
