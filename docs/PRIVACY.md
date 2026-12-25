# Privacy and threat model

Core app must work offline with no account, advertising SDK, telemetry SDK or INTERNET permission. Use Android Photo Picker, image-only ACTION_SEND/ACTION_VIEW URI grants or ACTION_OPEN_DOCUMENT fallback; avoid broad storage permissions. Preserve grants only where necessary, explain copied media and provide delete/relink. Source assets are never modified. The app disables Android backup and stores project JSON, hash-addressed screenshot copies and validated imported device assets (GLB plus manifest) only in app-private files; project documents never contain the source content URI or its grants. Imported device assets can be deleted by the user in the PHONE panel.

| Threat | Control |
| --- | --- |
| Malformed media/GLB | Bounded parse/decode, capability checks, explicit errors |
| Archive traversal/bomb | Validate paths, counts, sizes, hashes before extraction |
| URI and media leakage | No source URI in logs, scoped grants, explicit share |
| Crash/temp remnants | Atomic output, cleanup on startup, no unneeded retention |
| Dependency compromise | Pin versions, verify supply chain, review permissions |
| Motion data | On-device only, active session, explicit recording |

## Acceptance

Airplane-mode import/edit/export/reopen on physical device; inspect merged manifest and dependencies, backup rules and logs. No permission creep. Document deletion limitations for user-exported files and OS backups. Security reports follow [policy](../SECURITY.md).
