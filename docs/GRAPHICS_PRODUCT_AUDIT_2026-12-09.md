# Independent graphics and product audit — 2026-12-09

Status: proposed execution strategy, not visual acceptance. Audited source checkpoint `204c66650926efa5b384b525640ceff19bc9f93b`. Paper direction approved; blur rejected. Preserve all 142 canonical tickets and mandatory release gates. No renderer rewrite, release, signing, default-scene change or ticket closure authorized.

## Decision and evidence

Prioritize (1) sharp native Paper, (2) original industrial flagship, (3) controlled reflections and materials, (4) complete authored scenes, (5) canvas-first workflow. Geometry, optics, reflection shape and sharpness dominate visual quality; more infrastructure alone cannot deliver them. Run82 remains the last fully green preview in the supplied checkpoint; Run84 hit Maven Central HTTP429 after compilation/lint. Physical GPU, TalkBack and installed split-screen remain unverified.

Pinned source inspection:
- PhotoImport.kt:28,83 caps source decode at 2048 and sets target size. Log source, decoded, uploaded and projected dimensions before changing limits.
- FixtureViewport.kt:636,661 exposure f/16, 1/125, ISO100 and Linear grade; 794–805 sRGB texture, generated mipmaps, trilinear and anisotropy 4. Do not disable filtering blindly.
- FixtureViewport.kt:1045–1057 couples direct-light aim and IBL rotation; split the controls.
- FixtureViewport.kt:1147–1155 configures DOF and CoC; off for sharpness baseline.
- FixtureViewport.kt:1236–1305 creates a fresh standalone offscreen view with explicit grading, shadows, focus and dimensions but no explicit shared AA/quality policy in that method. Defaults might coincide: this is a hypothesis, not proof of blur.
- StudioChrome.kt persistent inspector reduces canvas space.
- Filament v1.81.1 Java View exposes setAntiAliasing, setMultiSampleAntiAliasingOptions, setTemporalAntiAliasingOptions, setDynamicResolutionOptions, setDepthOfFieldOptions, setRenderQuality and setScreenSpaceReflectionsOptions. IndirectLight exposes setRotation/setIntensity. gltfio base.mat.in contains clearcoat handling; engine material support does not imply all UbershaderProvider variants support every glTF extension.

## Execution gates (overlay, not replacement roadmap)

| Gate | Deliverable | Pass evidence |
|---|---|---|
| V0 | Freeze native sharp baseline on existing GLB | Original 1536×2048 PNGs, DOF off, unchanged source, matching projection, exact pixels/crops; existing color/alpha/lifecycle tests |
| V1 | Opt-in Paper recipe | Actual native front/hero/rear/side, directional backdrop, camera landmark match, no changes to saved poses or defaults |
| V2 | One authored flagship | Matched old/new asset renders, macro rail/lens, silhouette, original provenance, runtime LOD and memory |
| V3 | Reflection/material calibration | 64/128/256/512 probe A/B, independent aim/IBL, restrained highlights, screen fidelity |
| V4 | Author-approved Paper | Actual native originals and animation reviewed by owner; no automated visual pass |
| V5 | Canvas-first workflow | First-run editable Paper, collapsible inspector, stable canvas, native thumbs, 48dp and 200% font; hardware TalkBack gate retained |
| V6 | Pose/scene library and optical animation | Named save/apply/rename/delete/reorder, undo, project migration, actual thumbnails |
| V7 | Advanced formats and catalog | Capability-gated multi-device/foldables/60fps/4K/HDR/Main10/alpha; no silent fallback |

V0/V1 can proceed on old geometry; V2 asset lookdev in parallel only if it does not delay evidence. V4 requires V0–V3 plus actual user approval. Do not start new styles before Paper. Map progress to existing B05/B06/B07/B10/B13 tickets without changing their verification states. Stop repeated full matrix runs for docs-only edits; run existing required CI for production changes and use bounded targeted experiments before broad native certification.

## V0 sharpness protocol
Freeze screenshot hash, GLB hash/LOD, camera, finish, lighting, backdrop, screen fit, output and GPU. Capture original, live viewport buffer (not compressed chat image), PNG and 100% crops of text, rail, lens; alpha on black/white. Record surface size vs Compose bounds, source/decode/upload dimensions, rendered footprint, mipmap/filter settings and effective view options. Add synthetic text, slanted edges, grids and color patches; use matching projected ROIs and edge transition/MTF50 as diagnostic, not quality score. Record clips and frame timestamps.

One variable per comparison: DOF off/on; original vs capped source; actual surface size; dynamic resolution off/current; FXAA off/on; MSAA 1/2/4 supported; anisotropy 1/4/8 supported; diagnostic mipmaps comparison; TAA off vs converged history (standalone fresh view is not converged); 1× vs 1.5× render with correct linear-light low-pass downsample; preview vs still/video. Report negative results. No artificial sharpening halos, nearest filtering as production fix, or unverified hardware support.

Proposed shared quality policy: explicit diagnostic dynamic resolution off, TAA off, DOF off, FXAA off; test MSAA separately rather than mandate it. Apply same policy to preview/still/video with capability-specific exceptions logged. Preserve default production behavior until evidence. Verify actual offscreen MSAA resolve, alpha and video timing. Memory: 1536×2048 RGBA8=12 MiB, RGBA16F=24 MiB; 2× linear scale=4× pixels; multisampling and resolve overhead additional. Increase decode/export caps only with resource certification, preserve original source when possible.

## V1 Paper
Use frozen [reference](lookdev/paper/README.md) and recipe, not a new style. 3:4 1536×2048; FOV 28°, 85% projected extent, 1.5% down; hero yaw34 pitch−12 roll−13 distance ~0.391m; rear yaw151 pitch−12 roll12 ~0.390m. Verify native/offline camera convention by projecting screen corners and chassis landmarks. Fit actual projected mesh to each aspect, with near-plane safety; do not mutate saved poses. Background display-space endpoints (.68,.66,.61) to (.97,.95,.90), t=clamp(.15+.7*x+.35*(1-y),0,1). Mix display values then apply sRGB decode if required by material; verify patches and avoid double conversion. Exclude backdrop from transparent export. DOF/glare off for baseline; make preset opt-in and undoable. Store recipe/version in project-compatible state. Preserve screen replacement, orientation and contain/cover.

## V2 asset pipeline
Hybrid: original Blender master, scripted deterministic export/LOD, no competitor asset extraction. Keep generic legacy models and IDs. Start with flagship 162.8×77.6×8.2mm approximate envelope. Separate chassis, cover glass, black mask, rear dielectric glass, actual seams, antenna inserts, buttons and recessed port. Proposed starting primary bevel .35–.8mm, secondary .05–.15mm, seam .08–.18mm; design and inspect rather than blindly copy. Use flat normals on flat panels and continuous curved normals on bevels. Camera assembly: outer housing, chamfer, recessed shoulder, dark barrel, retaining ring, convex optical surface, restrained inner element and aperture-like dark detail. Lathed radial geometry; spherical sag R−sqrt(R²−r²) as candidate. Do not merely add concentric discs. Original clean industrial design, no random scratches.
Material starting points: homogeneous metal metallic1 roughness .18–.30; dielectric rear roughness .22–.38 and controlled clearcoat; ring metallic1 roughness .10–.20; dark barrel roughness .4–.65; lens dielectric .04–.12 with curved reflections. Calibrate with same light. Use tangents for directional rail anisotropy, local baked AO/normal detail only, no baked moving highlights.
Store master .blend and design/provenance outside APK; export GLBs in meters with named screen/glare contracts, validated UVs, tangents, normals, bounds and material IDs. Candidate triangle ranges high30–60k, medium15–30k, low7–15k are experimental, not hard targets. Relax 200KB target only with actual APK/load/PSS/frame time data. Use meshopt/KTX only after pinned importer support and native verification; preserve screenshot lossless content. Compare matched old/new front, side, rear and macros before rollout to other devices.

## V3 studio lighting and color
Separate direct azimuth/elevation/intensity from environment ID/yaw/intensity and optional ambient tint. Ordinary IBL intensity scales indirect contribution, not exclusively diffuse fill. Use offline HDR panel environments; 64/128/256/512 RGBA16F cubemaps with full mip chains ~.25/1/4/16 MiB. Compare source and cmgen prefilter rather than simply brighten. Author broad warm key, neutral strip, restrained rear fill and negative fill; background separate from reflections. Paper panel centers, half-extents and relative peaks remain in frozen recipe; not physical lux. If distant probe insufficient, prototype finite reflection panel ray-plane intersection in custom material (roughness-dependent footprint, no duplicate energy); LTC/parallax corrected IBL only after demonstrated need. SSR, transmission, thin-film and path tracing deferred. Native clearcoat is candidate, not approved art.
Keep Linear baseline (mean per-patch max-channel errors: Linear1.33, PBRNeutral26.83, ACESLegacy39.33, AgX59.67; separate production maximum error gate ≤12). First calibrate illumination and highlight rolloff. If single pass cannot satisfy both, prototype separate display-referred screen compositing using identical geometry/UV/camera/depth/coverage and correct alpha, then controlled reflection overlay. Verify transparent export, motion, video, color spaces, premultiplication and bandwidth. Never change global grading blindly or use fragile inverse tone mapping as default.

## Product and competitive evidence
PoseKit App Store 1.5.0 displayed on 2026-12-09: ambient tint/aim, Live Photo, improved HDR and optional Main10. Earlier release notes: reflection strength, optical keyframes, stable canvas, iPad mini, iPhone Duo (a device model, not proof of arbitrary multi-device scenes), tap import, reusable motions and higher-resolution video. Official claims are not installed measurements. Independent October20 walkthrough shows first-run scene, contextual controls, saved poses and current-frame share. Indian listing one rating, insufficient review sample. No matched PoseKit exports or physical speed benchmark. Do not invent parity scores.
Canvas-first compact layout: full-height stable viewport with contextual bottom tools; collapse/expand inspector without moving canvas; full-screen preview; tablet/landscape side dock only when useful. Native thumbnails generated from actual scene recipes, not illustrations. Start in an editable accepted Paper scene, import/replace media without resetting camera, finish or lighting; unified current frame/video export with explicit dimensions and cancel/progress. Saved poses named/reorderable and undoable; scene recipes include device/finish/camera/environment/shadow/background and independently editable fields. Preserve accessibility, persistence, offline operation.
Advanced media and sensor features are not blockers to one excellent Paper render.

## Acceptance and owner inputs
Capture native originals: front/hero/side/straight rear/rear oblique, macro rail/lens, landscape, transparent PNG, 3s clip. Verify exact dimensions, screen color and fit, alpha on both backgrounds, edge quality, highlight clipping, material separation, shadows, preview/export consistency. Store manifests with source hashes, commit, backend, GPU, quality settings, timings and memory. Blind comparisons use original PoseKit exports with same synthetic source, output, footprint, angle and closest finish; no DOF; random labels; report differences and steps, not invented scores. Owner: original PoseKit front/hero/rear/alpha/3s video and one editor recording; physical Adreno/Mali native tests and final art review. No approval inferred from CI.
Release requirements remain: physical GPU/codec/16KB, TalkBack/split-screen, thermal/PSS/FD, persistence/process death, dependency provenance/checksums, privacy/license/NOTICE, signing and maintainer authorization.

## Research ledger and evidence provenance
Directly inspected pinned GitHub source above; web rechecked official PoseKit and third-party walkthrough, Filament docs and Aurelia/LTC references on 2026-12-09. Additional references below are targeted reading/implementation leads, not a claim of full independent verification of every paper. No proprietary implementation inference.
- [PoseKit listing/history](https://apps.apple.com/in/app/posekit-quick-3d-mockup/id6809371445) — vendor feature claims.
- [Independent walkthrough](https://dailydesignchallenge.com/breakdowns/posekit/) — first-run and share workflow.
- [Aurelia walkthrough](https://youssef.studio/work/aurelia/walkthrough/) — original model, optical assembly, shaped lighting, compositing.
- [Aurelia production](https://youssef.studio/work/aurelia/) — macro and render-pass reference.
- [Filament theory](https://google.github.io/filament/main/filament.html) — BRDF and color pipeline.
- [Filament materials](https://google.github.io/filament/main/materials.html) — shading model capabilities.
- [Pinned View](https://github.com/google/filament/blob/v1.81.1/android/filament-android/src/main/java/com/google/android/filament/View.java) — AA controls.
- [Pinned IndirectLight](https://github.com/google/filament/blob/v1.81.1/android/filament-android/src/main/java/com/google/android/filament/IndirectLight.java) — independent IBL.
- [Pinned gltfio material](https://github.com/google/filament/blob/v1.81.1/libs/gltfio/materials/base.mat.in) — clearcoat provider code.
- [LTC code](https://github.com/selfshadow/ltc_code) — finite polygonal lighting experiment.
- [Disney BRDF](https://www.disneyanimation.com/publications/physically-based-shading-at-disney/) — coherent artist material parameters.
- [Walter GGX/refraction](https://www.cs.cornell.edu/~srm/publications/EGSR07-btdf.html) — microfacet rough glass.
- [Heitz multiple scattering](https://eheitzresearch.wordpress.com/240-2/) — energy compensation.
- [Toksvig](https://doi.org/10.1080/2151237x.2005.10129203) — normal filtering.
- [LEAN](https://userpages.cs.umbc.edu/olano/papers/lean/) — specular filtering.
- [LTC paper](https://eheitzresearch.wordpress.com/415-2/) — area lights.
- [Lagarde](https://seblagarde.wordpress.com/2012/09/29/image-based-lighting-approaches-and-parallax-corrected-cubemap/) — local probes.
- [TAA survey](https://research.nvidia.com/labs/rtr/publication/yang2020survey/) — history blur.
- [SMAA](https://doi.org/10.1111/j.1467-8659.2012.03014.x) — spatial AA.
- [PBRT](https://pbr-book.org/4ed/contents) — reference light transport.
- [Khronos glTF](https://registry.khronos.org/glTF/specs/2.0/glTF-2.0.html) — runtime asset contract.
- [Clearcoat](https://github.com/KhronosGroup/glTF/tree/main/extensions/2.0/Khronos/KHR_materials_clearcoat) — layered dielectric.
- [PBR Neutral](https://github.com/KhronosGroup/ToneMapping/blob/main/PBR_Neutral/README.md) — highlight compression.
- [Validator](https://github.com/KhronosGroup/glTF-Validator) — validation not art.
- [Blender bevel](https://docs.blender.org/manual/en/latest/modeling/modifiers/generate/bevel.html) — microchamfers.
- [Weighted normals](https://docs.blender.org/manual/en/latest/modeling/modifiers/normals/weighted_normal.html) — flat surfaces.
- [Principled BSDF](https://docs.blender.org/manual/en/latest/render/shader_nodes/shader/principled.html) — master materials.
- [Blender cameras](https://docs.blender.org/manual/en/latest/render/cameras.html) — projection.
- [Blender lights](https://docs.blender.org/manual/en/latest/render/lights/light_object.html) — finite light reference.
- [Blender glTF export](https://github.com/KhronosGroup/glTF-Blender-IO) — asset conversion.
- [meshoptimizer](https://github.com/zeux/meshoptimizer) — LOD/geometry.
- [KTX artist guide](https://github.com/KhronosGroup/3D-Formats-Guidelines/blob/main/KTXArtistGuide.md) — texture compression.
- [KHR_texture_basisu](https://github.com/KhronosGroup/glTF/tree/main/extensions/2.0/Khronos/KHR_texture_basisu) — runtime texture delivery.
- [Poly Haven license](https://polyhaven.com/license) — reference HDRIs.
- [Rotato reflections](https://rotato.app/help/change-reflections) — independent environment.
- [Rotato perspective](https://rotato.app/help/adjusting-3d-perspective) — camera workflow.
- [Rotato DOF](https://rotato.app/help/depth-of-field) — focus workflow.
- [Rotato shadows](https://rotato.app/help/custom-shadows) — grounded composition.
- [Rotato rendered view](https://rotato.app/help/rendered-view) — still workflow.
- [Rotato backgrounds](https://rotato.app/help/environment-background) — scene choice.
- [Rotato multiple devices](https://rotato.app/help/multiple-devices) — deferred composition.
- [ImageDecoder](https://developer.android.com/reference/android/graphics/ImageDecoder) — source scaling.
- [Android GPU Inspector](https://developer.android.com/agi) — hardware GPU evidence.
- [Perfetto](https://perfetto.dev/) — timing.
- [Khronos tile rendering](https://docs.vulkan.org/guide/latest/tile_based_rendering_best_practices.html) — attachment cost.
- [Android adaptive layouts](https://developer.android.com/develop/adaptive-apps/guides/adaptive-dos-and-donts) — stable editor.
- [Compose semantics](https://developer.android.com/develop/ui/compose/accessibility/semantics) — accessible controls.
- [Profoto strip softbox](https://www.profoto.com/int/en/products/light-shaping-tools/softboxes/rfi-softbox-1x4-variant) — reflection proportions.
- [LearnOpenGL diffuse IBL](https://learnopengl.com/PBR/IBL/Diffuse-irradiance) — irradiance.
- [LearnOpenGL specular IBL](https://learnopengl.com/PBR/IBL/Specular-IBL) — prefilter.
- [Mockuuups Studio](https://mockuuups.studio/) — finished scene selection.
- [Shapr3D](https://www.shapr3d.com/) — contextual 3D controls.

## Additional source finding and V0 first experiment
PhotoImport.kt screenPixels() has a second fixed resampling stage: 1536px height, roughly 717px width for PHONE. FieldNotesDemo itself generates 708×1536 for the flagship. VideoSceneRenderer explicitly requires 1536px fitted height for both still and recording snapshots; the importer also intentionally does not retain original content/provider URI. API26/27 BitmapFactory power-of-two sampling can be more conservative than API28+ ImageDecoder. These are potential detail-loss stages, not yet causal proof. Do not globally raise limits or persist original media without revisiting privacy/resource contracts.
First experiment adds bounded targetHeight 1536..2048 with unchanged default 1536 and native ScreenSharpnessProbeTest on API36. A newly drawn 2048-high diagnostic source passes through real decode; two exact 1536×2048 PNGs differ only in fitted texture height. Existing production quality, source cap, video contracts and appearance remain unchanged. CI extracts originals, central unscaled crops and dimensions/hash report. A green diagnostic proves captures exist, not that one is sharper. Actual evidence pending CI and inspection.

## V0 CI correction
Runs 48284125844 and 48284126063 failed host shell syntax: the previous script insertion interpreted the literal regex anchor followed by apostrophe as a replacement-string token and duplicated the remaining script. Restored the exact prior shell script and inserted the diagnostic using literal concatenation; removing the new block reproduces the prior file byte-for-byte. New block passed local bash -n, mocked API36 capture and unscaled crop extraction, and API26 skip; local mock used Python with Pillow installed instead of CI's /usr/bin/python3. Full host suite and real Android results remain pending. No test weakening or production behavior changes.
