# ADR 0007: Prototype gradient backgrounds and visual swatches

Status: accepted for the GLES 2.0 prototype only; extends ADR 0006 and does not close M0 or M3.

Context: M3 and feature parity call for solid and gradient backgrounds. The blind audit found AndroidMocks exposed its four solid backgrounds only as text chips, while PoseKit's public screenshots show visual backdrop swatches including gradients. Existing M3 gates require screen colors and transparent alpha to stay stable.

Decision: add two original display-space vertical two-stop gradient presets (`MIDNIGHT`, `AURORA`) to `BackgroundPreset` alongside the four solid presets, keeping normalized 0..1 top and bottom RGB components in the pure-Kotlin model. On the existing GL renderer thread, create a small dedicated GLES 2.0 background program in `onSurfaceCreated`; for opaque gradient output, draw one full-screen triangle strip after clear with depth test disabled and depth writes off, then restore state before the scene program. Solid presets keep the existing `glClear` path. Transparent output skips the background pass entirely and clears to alpha zero. Compose draws each preset as a vertical-gradient swatch with a selected border and text label. Existing project schema names remain valid; new preset names use the same enum field without a schema change.

Alternatives: uploading generated gradient textures adds GL texture ownership and lifecycle work; replacing the scene shader with a unified background/scene shader risks the unlit screen color gate; a custom angle/color gradient editor is larger UI scope and deferred; copying PoseKit's backdrop assets or layout was rejected.

Limitations: vertical two-stop display-space gradients only, with no arbitrary angle, custom stops or scene imagery. Hosted-emulator checks do not establish vendor-specific color or alpha-fringe behavior. Rollback: remove the two enum values, background shader/buffer and swatch composable, restoring the prior `glClear`-only path and text chips; projects saved with a removed preset name would need migration or rejection.
