# Device asset pipeline

Use Blender to author original generic slab, rounded phone and tablet meshes; derive proportions from independently recorded measurements or public factual dimensions, not extracted CAD or branded models. Branded device names/appearance require separate rights review. The current prototype generates three original unbranded phone shapes in Kotlin (`DeviceLibrary`) with explicit dimensions and screen aspect metadata, and imports user-supplied devices end to end: the PHONE panel picks a GLB plus its manifest with the system document picker, `GlbDeviceValidator` preflights both on an IO worker, `LocalDeviceStore` stores the pair as app-private files, `ImportedDeviceCatalog` merges the result with the built-ins (bounded to eight imports) and the existing preview/export pipeline renders it. No GLB binaries are approved or shipped.

## Authoring contract

Use meters, +Y up and +Z toward the screen; center the body at the origin and apply transforms. Export separate `body` and `screen` nodes (a `glass` node is optional), normalized screen UVs and outward normals. Define screen width/height, corner radius, screen aspect and model bounds in metadata. A foldable later requires hinge axes, separate screen IDs and validated angular limits. Export GLB with no external paths; validate glTF, triangle budget and material extensions. Keep editable Blender source only if redistributable.

## Import safety

Inspect GLB headers/chunk lengths before GPU allocation; reject external URI references, unsupported required extensions, oversized textures or excessive geometry. Limit asset file size to proposed 50 MiB, 200k triangles, 4096 texture edge, and total decoded memory budget; refine after M0. Show error with remediation. Never accept arbitrary shader binaries in imported packages.

## Pure-Kotlin preflight

`GlbDeviceValidator.parseManifest` reads a bounded schema-version-1 JSON manifest with `id`, `displayName`, `sha256`, `dimensionsMeters` (`width`, `height`, `depth`) and `screenAspect`; `validate` checks that record against a GLB before renderer allocation. It validates GLB 2.0 chunk lengths, strict bounded JSON, embedded buffer/accessor ranges, triangle indices, body bounds, centered screen bounds, screen aspect and 0–1 screen UVs. It rejects URI references, extensions, sparse accessors, animations, skins, morph targets, non-triangle primitives and non-identity body/screen transforms. Accepted images must be embedded PNG or JPEG. An accepted GLB is converted into a `DeviceDefinition` in scene units (10 per meter) using the renderer's 8-float vertex layout; meshes without NORMAL data get flat face normals and screen UVs pass through unchanged, because glTF and the built-in screen plane share a top-left UV origin. The report's `sourceGeometryBytes` counts accessor bytes read from the file and `geometryBytes` counts the converted renderer data.

Limits are 50 MiB per GLB, 64 Ki characters per manifest, 4 MiB of GLB JSON, 200,000 triangles, 32 MiB of decoded geometry, 4096 pixels per texture edge and 32 MiB of estimated decoded RGBA textures. The validator is synchronous and pure JVM; call it on an IO worker. It checks PNG/JPEG headers and dimensions but does not fully decode texture pixels, verify outward normal direction or render the model. It also does not prove asset rights. Persisted devices revalidate against their manifest on load; pairs that fail are skipped and their files preserved. Packaged assets still need a complete approved entry in `assets/licenses/manifest.json` and human provenance review.

## Acceptance

Three original models render from front, rear and oblique views with readable screen, correct bounding dimensions within 1% of manifest and no missing textures. Each asset has SHA-256, source, creator, SPDX license or reviewed terms and provenance record. See [asset policy](ASSET_LICENSING.md). No GLB binaries are approved or shipped. Imported device bodies currently render untextured (validated GLB image data is not yet uploaded), so "no missing textures" is not yet exercisable for imports, and hosted CI is not physical-device evidence; M2's manifest/import gates and T03 remain open.
