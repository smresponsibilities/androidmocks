# Shader pipeline

Use Filament material tooling matched to the engine release. Body materials use physically plausible roughness/metalness and original geometry; screen content uses a separately addressable material with controlled emissive/unlit behavior, avoiding exposure-driven washout. Validate a lit glass layer separately; avoid double reflections and z-fighting. Do not assume unsupported glTF extensions work.

## Color contract

Decode source orientation and color metadata; normalize first supported path to SDR sRGB. Convert color textures to linear for shading; normal/roughness/metallic maps are data, not sRGB. Tone-map scene lighting deliberately; preserve UI colors by a tested screen path. Define output transfer, alpha convention and video range explicitly. Avoid double gamma and premultiplied-alpha halos. HDR/wide gamut requires separate test evidence.

## UV and effects

Screen uses a declared UV rectangle and fit mode (contain/cover, default contain), never stretch. Surface video transforms and decoder crop are applied once. Test labeled corners and one-pixel borders. Use camera focus distance in meters; map UI focus slider through scene depth, clamp near/far. DOF should blur foreground/background without destroying focal-plane text. The in-focus range around the focal plane is user-adjustable (blurRange, meters; the depth offset is divided by it before the amount ramp) and the video path shares the same ramp. Shadows and reflections are optional quality tiers.

## Acceptance

A 24-patch synthetic chart checks screen color (target mean absolute channel error at most 3/255 for the unlit still path while body lighting and background change). Alpha edges composited over black and white must show no dark fringe. The GLES 2.0 prototype uses a bounded 3×3 screen-texture blur from view-space depth in meters and draws a camera-space focus-plane outline in preview only; it is a prototype effect, not physical lens simulation. Record material compiler versions and screenshots. Fail unsupported materials explicitly or use a documented fallback.
