# Project file format

## Implemented local Studio schema 6

Each project now remembers the selected still aspect, resolution, PNG/JPEG and
transparency as its `stillExport` recipe. Reopening or copying a project
restores those values. Gallery, Files and Sharesheet destinations are not saved,
and restoring a project never starts an export. JPEG recipes are always opaque.

Schemas 1–5 open with the previous defaults (Match Preview, 1440, transparent
PNG). A later edit can write schema 6; the previous valid manifest remains the
backup. Older builds refuse unsupported newer manifests instead of silently
dropping settings. Unknown recipe keys, opacity/format conflicts and any other
resolution are rejected without a partial write.

## Portable project proposal

Room could index project ID/title/modified time and export history; canonical
scene JSON plus managed asset files would support versioning. Proposed portable `.androidmocks` ZIP contains `project.json`, `media/`, optional `models/`, and `manifest.json` with SHA-256 and rights metadata. Export portable package is explicit and warns it contains original user media.

## Schema v1 proposal

`schemaVersion` integer, UUID `projectId`, `scene` camera/background/lights/entities, `timeline` durationUs/tracks, `media` stable IDs/hashes/relative paths, `exportDefaults`. Units: meters, quaternion xyzw, integer microseconds, explicit color space. Entity IDs stable across edits. JSON must reject nonfinite values and invalid references. Do not serialize Android URI grants as portable paths. Store local references only in app-private project index.

## Safety and durability

Write temporary JSON then atomic replace where available; preserve last valid revision, reconcile index on startup. Migration copies original before transformation; unsupported newer schema opens read-only or fails with clear message, never destructive downgrade. ZIP import rejects absolute paths, `..`, symlinks, duplicates, oversized entries, decompression bombs and external URLs. Proposed limits: 500 MiB compressed, 1 GiB total extracted, 1000 entries, bounded ratio; refine with device testing. Verify hashes before commit and clean staging on failure.

## Acceptance

Round-trip semantic equality, migration fixture, process-kill recovery, missing media relink, corrupted archive and path traversal rejection. No source media leaves app storage without user action.
