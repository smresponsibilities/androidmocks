# Rendering engine

## Decision and alternatives

Filament is the first candidate: upstream offers Android GLB, PBR and render-target samples. Raw OpenGL ES gives timestamp control but adds shader/asset/lifetime work; Vulkan increases complexity and device variance; a WebView is not the production 3D foundation. SceneView is an optional integration wrapper to evaluate, not a required dependency. See [sources](RESEARCH_SOURCES.md).

## Frame graph

Load validated GLB → map screen material → update transforms and camera → light with IBL/direct lights → render color/depth → optional DOF/AA → composite background/alpha → present or export. Use right-handed meters, camera quaternion, explicit vertical FOV and aspect. Maintain near/far planes from scene bounds. Preview may lower resolution; it must not change camera geometry or crop.

## Lifecycle and GPU

Attach native window after size is known; stop scheduling when invisible. On resize update viewport and camera atomically. Handle a failed beginFrame; never end an unbegun frame. Destroy swapchains only when safe, detach surfaces, release textures/materials/entities and engine in documented order. Keep GPU readbacks asynchronous with bounded buffers. Capture a lost surface and rebuild from immutable state. Test OpenGL first; Vulkan is a separately gated backend.

## Acceptance

Checkerboard shows correct orientation and no stretch; near/far clipping and orbit pole handling are tested. 100 surface recreation cycles and repeated imports do not crash or show monotonic resource growth. Golden comparisons use synthetic scenes; tolerate GPU differences as specified in [testing](TESTING_STRATEGY.md). No fake 2D transform replacement for 3D.

## Prototype controls

The original GLES 2.0 prototype converted its 0.1-world-unit scale to meters for camera focus, applies directional light only to the generic body, and leaves screen RGB on an unlit path. Its camera-space focus-plane outline is preview-only; still export can clear to alpha zero or use one of four display-space background presets. The depth effect is a bounded screen-texture blur approximation, not full-scene lens simulation. See [ADR 0006](adr/0006-prototype-lighting-focus.md).

The current candidate uses Filament and does not build the original prototype renderer.
