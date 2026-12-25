# Feature parity

Baseline: publicly advertised [PoseKit listing](https://apps.apple.com/in/app/posekit-quick-3d-mockup/id6809371445), 2026-12-04. Every AndroidMocks row is planned. Unknown means not established by the source, not absent.

| Capability | PoseKit public claim | AndroidMocks target | Gate |
| --- | --- | --- | --- |
| Real-time 3D and camera presets | Yes | M1 | T01, T02 |
| Realistic phones | iPhone models | M2 generic Android devices first | T03 |
| Depth of field | Yes | M3 | T04 |
| Solid/gradient/transparent backgrounds | Yes | M3 | T05 |
| Image/video source and trimming | Yes | M1/M4 | T01, T06 |
| Motion follows phone | Yes | M5 | T09 |
| Social aspects | Yes | M1/M3 | T05 |
| PNG/JPEG output | Yes | M1/M3 | T05 |
| H.264 MP4, 30/60 fps | Yes | M4, 60 fps conditional | T07 |
| HEVC alpha MOV | Yes | Experimental only | T07 |
| Recording indicator cleanup | Advertised | Optional reversible manual mask; deferred | T06 |
| Local processing | Advertised | M1 onward | T10 |
| Custom GLB | Unknown | M2 | T03 |
| Multi-device, timeline, templates | Unknown | M4/M5 | T08, T11 |
| Open-source license | Unknown | Apache-2.0 project; assets separate | T12 |

Current prototype progress: clean-room implementations exist for local image import, a preview-first control dock with direct orbit/pinch gestures, generic 3D phone preview, three built-in unbranded phone shapes, validated user GLB device import with a bounded imported-device library and app-private storage, visual one-tap camera pose tiles, lighting/background/focus controls including visual solid and vertical-gradient background swatches, transparent PNG output and social export frames (9:16, 4:5, 3:4, 1:1, 16:9). No parity row is claimed complete until its acceptance gates and retained evidence pass.

See [test definitions](TESTING_STRATEGY.md). Do not present parity as achieved until gates pass.
