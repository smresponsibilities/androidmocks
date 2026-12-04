# M0 synthetic render fixture

Generate an original, deliberately simple, chamfered 3D device slab with a separate unlit screen and embedded asymmetric checkerboard. This is an engineering fixture, not a finished commercial device model. No external assets or competitor files are used. The generator and tests are Apache-2.0 repository source; output is generated locally, not shipped or included in the asset inventory.

Run:

    python3 scripts/generate_render_fixture.py --output /tmp/androidmocks-fixture.glb
    python3 -m unittest discover -s tests -p test_render_fixture.py -v

Use a fresh output filename; the CLI refuses to overwrite. The generator requires only Python standard library. Dimensions in meters: enclosure 0.072 × 0.150 × 0.0084, screen 0.064 × 0.138, screen sits 0.00015 in front of the body. Positive Z is front, positive Y is up. Body and screen are independently addressable meshes, with front/rear caps, chamfered XY outline and real side thickness. The screen UV origin is top-left, with red/green/blue/yellow quadrants. Color checker is synthetic, not an accurate color-calibration chart.

## Acceptance boundary

The tests verify binary framing, aligned bounded buffer views, reproducibility, dimensions, outward winding, unit normals, independent screen UVs and embedded PNG integrity. These are offline structural tests, not Khronos validator or GPU rendering results. Use the [glTF specification](https://registry.khronos.org/glTF/specs/2.0/glTF-2.0.html) and [official validator](https://github.com/KhronosGroup/glTF-Validator) for external validation before B02.

For B02, import the fixture in the chosen Filament release, record front/rear/oblique images, check UV orientation and visible thickness, repeat lifecycle stress and compare on Adreno and Mali devices. Do not mark B02 complete on these structural tests alone. Any production use requires a reviewed manifest entry and rights review. No Android app changes, no renderer dependency, no shipped GLB, no physical GPU evidence are part of this PR.

## External conformance gate

The fixture workflow generates two independently written GLBs, compares their bytes, then runs the official [Khronos JavaScript validator](https://github.com/KhronosGroup/glTF-Validator/tree/main/node) at npm version 2.0.0-dev.3.10, locked by package SHA-512 integrity. The integrity value is cross-checked against the published [glTF VS Code extension lockfile](https://github.com/AnalyticalGraphicsInc/gltf-vscode/blob/master/package-lock.json). npm lifecycle scripts are disabled. The validator rejects errors and warnings, prints its JSON report and does not require external assets. For a local run, use `npm ci --ignore-scripts --prefix tools/gltf-validation` then `node tools/gltf-validation/validate.cjs /tmp/androidmocks-fixture.glb`. This is a distinct conformance gate, not evidence of physical GPU compatibility.
