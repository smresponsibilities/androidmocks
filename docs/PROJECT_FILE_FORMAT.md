# Project file format

## Local project storage

The current runtime stores one project under app-private `filesDir/projects/current/`: `project.json`, a last-valid `project.json.bak`, and imported screenshots in `media/<sha256>.png`. JSON and media are written through same-directory temporary files, synced, then atomically replaced where the filesystem supports it. Screenshot files are content-addressed and verified before decode. The document stores only a SHA-256 media reference; Android content URIs and URI grants are never serialized. App backup is disabled. Startup removes stale temporary files and unused managed media while retaining the current and backup revisions.

Schema v2 JSON contains `schemaVersion`, UUID `projectId`, `title`, a built-in `deviceId`, camera pose, studio settings, an `exportFrame` preset, `timeline` (`durationUs` and camera `keyframes`), integer-microsecond `playheadUs`, `motionEnabled`, and nullable `mediaSha256`. Camera yaw/pitch are degrees, distance is renderer-world units, focus distance is meters, and all serialized floats must be finite and within supported ranges. Keyframes are unique and sorted; the track is bounded to 60 seconds and 120 keys. Unknown device IDs and export-frame names are rejected. Version 0 and version 1 documents migrate with stable defaults; v1 projects keep their scene, motion, timeline and media fields and receive the built-in soft-corner device and 9:16 frame. The original bytes are kept as the backup before the migrated document is written. Unsupported newer schemas open read-only rather than being downgraded. If media is absent or its hash fails, scene state is retained and the UI asks the user to reimport the screenshot.

## Portable package proposal

A future explicit `.androidmocks` ZIP may contain `project.json`, `media/`, optional `models/`, and a `manifest.json` with hashes and rights metadata. Portable import/export is not implemented. When it is, reject absolute paths, `..`, symlinks, duplicates, oversized entries, decompression bombs and external URLs; proposed limits are 500 MiB compressed, 1 GiB extracted, 1000 entries and a bounded compression ratio. Portable export must warn that it includes original user media.

## Acceptance

JVM tests cover semantic round-trip, v0/v1 migration, device/export-frame/field/range validation and newer-schema rejection. Instrumentation tests cover local screenshot hash verification, re-instantiating the store, backup recovery after corruption, missing-media reporting, startup media cleanup that retains current and backup revisions, migration backup preservation, and newer-schema read-only behavior. Real process-kill recovery, media relink flow, low-storage failures and physical-device durability still require validation.
