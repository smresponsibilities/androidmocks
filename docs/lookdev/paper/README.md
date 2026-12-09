# Paper — selected visual direction

**Decision, 2026-12-09:** the user said the Paper study looks good. Select Paper as the first native visual target. This is a direction approval, not approval of the existing Android render, the separate optical geometry experiment, or the final product. Do not restart the three-style exploration. Noir and Mineral remain archived reference studies.

## Reference contract

Paper is a warm, softly directional neutral backdrop, a large diagonal phone silhouette, restrained cool-silver rail, dark screen edge and original readable Field Notes screen. Prefer deliberate negative space and asymmetric reflections, not a gray halo around the device. Preserve the front study's identity; improve rear optical construction independently without changing the selected look.

The exact offline renderer is [lookdev.py](lookdev.py); [paper-reference.json](paper-reference.json) freezes camera, materials, background, panel dimensions and hashes. The software rasterizer uses the actual original GLB mesh, not a generated illustration; its shading is approximate and does not establish native quality. The relative peaks and display-space background values are not Filament lux or linear-light parameters. The native camera convention and color conversion must be checked rather than copied blindly.

| Reference | Setting |
|---|---|
| Canvas | 600 × 800 (3:4) |
| Hero | Yaw 34°, pitch −12°, roll −13°, approximately 0.391 m |
| Rear | Yaw 151°, pitch −12°, roll 12°, approximately 0.390 m |
| Composition | 28° vertical FOV; maximum projected extent 85%; offset 1.5% down |
| Warm background | Display RGB endpoints (0.68, 0.66, 0.61) → (0.97, 0.95, 0.90), directional blend |
| Rail | Linear RGB (0.48, 0.49, 0.51) |
| Rear | Linear RGB (0.40, 0.38, 0.34) |
| Screen | Original Field Notes texture; do not grade or recolor it |

## Reproduction

Exact source blob is 65799d7ef07eecb48074130dbdf79d0c2ba9382c. NumPy 2.3.5 and Pillow 12.3.0 reproduced both Paper images byte-for-byte from the existing research archive on 2026-12-09.

1. Use the original research ZIP delivered in chat (SHA256 20d670ca71c1ca191142cfd0d70ee119eeba387ffd46efc17de8aa3dda0211ee), or recover exact inputs from [Run 82 preview](https://github.com/smresponsibilities/androidmocks/actions/runs/48165487629/artifacts/16222527124) and [Run 81 API36 evidence](https://github.com/smresponsibilities/androidmocks/actions/runs/48158172656/artifacts/16216918756). GitHub Actions artifacts expire; archive these locally before expiry.
2. Place original phone-high.glb (from the APK assets) and hero-video/shared-screen.png beside lookdev.py, renaming the latter shared-screen.png. Verify both input hashes in paper-reference.json. Work in a scratch directory so reference generation does not dirty the repository.
3. In a Python environment with the stated NumPy and Pillow versions, run python lookdev.py. The historical script also generates Noir and Mineral for reproducibility, not for production selection.
4. Compare output/paper-hero.png and output/paper-rear.png with the exact hashes in the JSON. Other machines may differ in low-order numerical rounding; do not silently replace the reference when a hash differs.

The full binary research ZIP and reference PNGs are delivered separately in chat, not committed in this documentation change. The source and machine-readable recipe are durable in Git.

## Next native delivery (single flagship)

- Paper is an opt-in authored scene preset first; do not change any existing saved scene or global default. The apply operation must be one undoable edit and leave source media untouched. Keep all fields individually editable.
- Match Paper's front composition and backdrop first. Implement a bounded directional background with correct sRGB/linear handling, consistent preview/export crop and transparent-layer exclusion. Compare matched 3:4 720×960 exports with the historical reference and existing native baseline; do not use the old 720×1280 matrix as a direct composition match.
- Fit the actual phone bounds and optical details to 85% maximum projected extent where feasible; no accidental clipping, no stretching the media. Use native camera projection to solve fit; adjust quaternion convention with real orientation evidence.
- Translate panel intent (broad warm key, narrow neutral edge, soft rear fill) into pinned Filament-supported lighting and environment controls. No promise of finite panel parallax from a distant cubemap. Tune native results against the reference, not a guessed physical-unit conversion.
- Preserve seven-patch color tolerance, all-corner transparent alpha, source orientation and exact dimensions. Retain actual native still/video and lifecycle tests, 48dp and 200% accessibility. Inspect full-resolution front, rear, side and macro; correct optical geometry only after comparing Paper-front without it.
- Present a real native comparison for approval. The existing Paper look is selected; final native quality and rear details still need acceptance. No other scenes, tablet/slab rollout or promotion to default until that gate.

See [premium redesign](../../PREMIUM_VISUAL_REDESIGN.md) and [shipping plan](../../STUDIO_SHIPPING_PLAN.md) for the retained broader research and release gates.

## Sharpness rejection and high-resolution reference — 2026-12-09

User selected Paper art direction but subsequently rejected the blurry image. This does not authorize final visual approval. Preserve the original 600x800 reference and its hashes. Re-rendered the exact archived offline script with only W,H=1800,2400 and the styles loop restricted to Paper; direct rasterization of original mesh and source screenshot, not upscaling or sharpening. Same camera, composition, lights, and material settings. Hero SHA256 a62d0635a6de7f244648dc871d6d0fe4da278624d65763fcb3011b9fa2696cc4; rear SHA256 645d8461a2f153267dc18954d95298dbd21378175fe0a3d5f681b4958c098fe3. Both delivered as PNG in chat, not committed as binary. Offline output is not proof of Android sharpness; original texture sampling and approximate shading still limit detail. Require a real native full-resolution 3:4 PNG (1536x2048 within current long-edge cap), 100% screen/rail/lens crops, no optical DOF on the sharp baseline, proper antialiasing and source-fit/color fidelity. Separately inspect preview versus exported file; do not infer the cause of user-observed blur without matching capture. High-resolution native export beyond current cap requires explicit capability and resource gates. Do not mark visual quality accepted.

Run84 48174805786 on 07bd719: compilation and strict lint passed, dependency candidate generation failed resolving Filament 1.81.1 POM due to Maven Central HTTP429. Both native lanes and preview skipped. Run82 c9d5f14 is still the most recent verified preview; no test relaxation, release or signing approval.

## Next native implementation
[Independent graphics audit](../../GRAPHICS_PRODUCT_AUDIT_2026-12-09.md) V0/V1 defines source-to-export sharpness isolation and opt-in Paper recipe. Preserve exact frozen recipe; verify coordinate conventions, display RGB conversion, DOF-off reference and actual projected footprint. Native originals and 100% crops are mandatory. No visual approval, no new styles or default changes.
