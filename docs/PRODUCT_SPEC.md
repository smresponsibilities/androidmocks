# Product specification

## Audience and jobs

App developers need promotional screenshots; designers need accurate UI presentation; creators need short product videos without a desktop workflow. Success means a user can import a screenshot, frame it and export a usable image without account creation or network access. The first prototype covered local screenshot import, a generic 3D phone preview and 1080p PNG export; production readiness, device compatibility and the remaining requirements are not yet established.

## Requirements

| ID | Requirement | Acceptance |
| --- | --- | --- |
| P01 | Local image import | JPEG/PNG with EXIF orientation; invalid input gives actionable error; source untouched |
| P02 | Real 3D scene | Camera orbit, pan, zoom, reset; screen mapping remains attached to mesh |
| P03 | Device selection | Generic devices with declared dimensions and screen surface; switch preserves source |
| P04 | Photography | Focus target, lighting, background, aspect and exposure controls; reset available |
| P05 | Still output | Exact dimensions, PNG transparency or opaque JPEG, no forced watermark |
| P06 | Video import and export | Trim and preview source, 1080p30 where supported, explicit codec fallback |
| P07 | Motion | Calibrated tilt with opt-out and accessible manual equivalent |
| P08 | Projects | Save/reopen, undo/redo, safe migration and missing-media recovery |
| P09 | Offline privacy | Core flow works in airplane mode; no broad storage or network permissions |
| P10 | Accessible UI | TalkBack labels, keyboard/switch alternatives, reduced motion, 48 dp targets |
| P11 | Advanced composition | Multiple devices, text, layers and shareable templates after memory validation |

## Non-goals

No CAD replacement, cloud render farm, mandatory login, copied iOS UI, automatic inference of hidden screen content, or guaranteed export capabilities across every handset. Do not strip recording indicators by default; optional explicit crop/mask should be reversible. No deceptive affiliation claims.

## Product metrics

Use consented manual usability studies rather than default telemetry: time to first export target under 60 seconds for a prepared screenshot; completion target 4/5 participants in a pilot, then expand sample. Track failures by documented synthetic repros. These are proposed goals, not measured results.

See the [Studio shipping plan](STUDIO_SHIPPING_PLAN.md) for the integrated candidate and its actual gates.
