# UI/UX specification

## Editor flow

Projects → New/import → device picker → viewport/editor → export sheet → progress/result. Compose layout: top project name and undo/redo, central real-time viewport, bottom inspector tabs Device, Camera, Light, Background, Motion, Timeline. Use original visual language, not copied competitor screens. Responsive landscape/tablet layouts and safe insets. Viewport tap selects device; explicit controls duplicate gestures; reset and fit are always reachable.

## States

Empty project explains import. Loading displays cancellable progress. Unsupported format gives reason and next action. Missing project media offers relink. Export sheet shows dimensions, format, capability availability, estimated storage (label estimate) and background/transparency limitations. Failure retains project and offers retry with supported settings. Never silently alter requested output.

## Accessibility

48 dp touch targets, content descriptions, logical TalkBack order, contrast, large fonts, reduced motion, non-color indicators and accessible numeric alternatives for sliders/gestures. Motion control is optional. Use undo/redo for committed edits with drag coalescing. Keep destructive delete behind confirmation and offer undo where safe.

## Acceptance

Five-task manual usability script: import, rotate, change lighting, export, reopen. Test font scale 200%, landscape, TalkBack and no sensor. Record observed issues, not fabricated scores. First-export goal in [product spec](PRODUCT_SPEC.md).
