# ADR 0006: Lighting, focus and alpha in the renderer prototype

Status: accepted for the GLES 2.0 prototype only; does not close M0 or select a production renderer.

Context: M3 needs editable lighting and backgrounds, a visible focus plane, depth-of-field feedback, transparent still output and stable screen color while the prototype remains buildable in hosted CI.

Decision: keep all GL work on the existing renderer thread. Use a directional-light shader for the generic body, four code-authored background colors, an explicitly unlit screen path, and a bounded 3×3 screen-texture blur driven by view-space depth in meters and a visible camera-space focus-plane outline. Transparent export clears RGBA to alpha zero and omits the preview-only focus overlay; opaque export uses the selected background preset.

Alternatives: adding Filament now would alter the accepted CI-runnable prototype before the Adreno/Mali feasibility gate; a depth-texture post-process requires a separately verified GLES extension/backend; fixed lighting and no focus visualization would fail M3's interactive acceptance. These remain candidates after the hardware feasibility evidence exists.

Limitations: this is a screen-texture blur approximation, not a physical lens or full-scene depth-of-field effect. The body has simple directional shading without shadows or reflections. Hosted-emulator image checks do not establish vendor-specific alpha, color or performance behavior. Rollback is limited to removing the new controls/settings and restoring the prior shader; no persisted project format depends on these values.
