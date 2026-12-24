# Technical research sources

Reviewed public source excerpts on 2026-12-04; links are primary references. Technical feasibility is not a completed experiment. Re-read version-specific APIs before implementing.

| Source | Decision supported | Remaining uncertainty |
| --- | --- | --- |
| [PoseKit App Store](https://apps.apple.com/in/app/posekit-quick-3d-mockup/id6809371445) | Public feature benchmark | No hands-on competitor test |
| [PoseKit public site](https://posekit.io/) | Local MCP/CLI render and keyframe positioning claims | Vendor-reported only; no implementation access |
| [Mockup3D Studio public README](https://github.com/thebigskyz/mockup3d-studio) | Clean-room UX benchmark for device choice, angle presets and social frames | Independent MIT project, not PoseKit; its code/assets were not copied |
| [Filament repository](https://github.com/google/filament) | Native PBR and glTF candidate | Version/API/GPU compatibility |
| [Filament Android samples](https://github.com/google/filament/blob/main/android/samples/README.md) | Render targets, transparency, external textures | Exact alpha and video timing on hardware |
| [Filament Stream](https://github.com/google/filament/blob/main/android/filament-android/src/main/java/com/google/android/filament/Stream.java) | External video texture candidate | Frame acknowledgement and synchronization |
| [Filament Renderer](https://github.com/google/filament/blob/main/android/filament-android/src/main/java/com/google/android/filament/Renderer.java) | Readback API | Driver restrictions, buffer lifecycle |
| [glTF 2.0 specification](https://registry.khronos.org/glTF/specs/2.0/glTF-2.0.html) | UV, materials, color conventions | Extension subset in chosen version |
| [Blender glTF exporter](https://github.com/KhronosGroup/glTF-Blender-IO) | Asset tooling | Export validation and rights |
| [Media3 Transformer](https://developer.android.com/media/media3/transformer) | Trimming and transcoding candidate | Deterministic 3D compositor integration |
| [MediaCodec](https://developer.android.com/reference/android/media/MediaCodec) | Surface codec pipeline | Exact PTS bridge and quirks |
| [VideoCapabilities](https://developer.android.com/reference/android/media/MediaCodecInfo.VideoCapabilities) | Capability negotiation | Real configuration and sustained throughput |
| [Photo Picker](https://developer.android.com/training/data-storage/shared/photo-picker) | Scoped media access | Provider persistence behavior |
| [Motion sensors](https://developer.android.com/develop/sensors-and-location/sensors/sensors_motion) | Rotation vector | Orientation calibration on hardware |
| [SensorManager](https://developer.android.com/reference/android/hardware/SensorManager) | Coordinate remap/quaternion | Sensor availability |
| [GitHub Actions secure use](https://docs.github.com/en/actions/reference/security/secure-use) | Read-only CI and SHA pinning | Repository rules configuration |

## Follow-up research

M0 must evaluate exact compatible versions, API floor, surface timestamp bridge, transparent readback, device memory and codec alignment. Room, MediaStore, Play target SDK and F-Droid rules are candidates requiring version-specific review. No external links are fetched by docs CI; link availability is reviewed manually to avoid flaky gates.
