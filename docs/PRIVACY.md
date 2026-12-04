# Privacy and threat model

Core app must work offline with no account, advertising SDK, telemetry SDK or INTERNET permission. Use Android Photo Picker or ACTION_OPEN_DOCUMENT fallback; avoid broad storage permissions. Preserve grants only where necessary, explain copied media and provide delete/relink. Source assets are never modified. App-private cache and project data are excluded from cloud backup unless explicitly designed and disclosed; check platform backup behavior at implementation.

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
