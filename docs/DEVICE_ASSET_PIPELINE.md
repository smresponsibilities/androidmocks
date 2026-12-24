# Device asset pipeline

Use Blender to author original generic slab, rounded phone and tablet meshes; derive proportions from independently recorded measurements or public factual dimensions, not extracted CAD or branded models. Branded device names/appearance require separate rights review. The current prototype generates three original unbranded phone shapes in Kotlin (`DeviceLibrary`) with explicit dimensions and screen aspect metadata; Blender-authored GLB assets, hashes and imported model validation remain open.

## Authoring contract

Use meters, consistent axes, origin at device center, apply transforms, named `body`, `screen`, `glass` nodes, normalized screen UVs and outward normals. Define screen width/height, corner radius, screen aspect and model bounds in metadata. A foldable later requires hinge axes, separate screen IDs and validated angular limits. Export GLB with no external paths; validate glTF, triangle budget and material extensions. Keep editable Blender source only if redistributable.

## Import safety

Inspect GLB headers/chunk lengths before GPU allocation; reject external URI references, unsupported required extensions, oversized textures or excessive geometry. Limit asset file size to proposed 50 MiB, 200k triangles, 4096 texture edge, and total decoded memory budget; refine after M0. Show error with remediation. Never accept arbitrary shader binaries in imported packages.

## Acceptance

Three original models render from front, rear and oblique views with readable screen, correct bounding dimensions within 1% of manifest and no missing textures. Each asset has SHA-256, source, creator, SPDX license or reviewed terms and provenance record. See [asset policy](ASSET_LICENSING.md). Current built-in Kotlin shapes are code-authored and not yet shipped GLB assets, so M2's manifest/import gates remain open.
