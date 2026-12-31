# Project file format

## Shipping single-device format: version 7

Each project now remembers the selected still aspect, resolution, PNG/JPEG and
transparency as its `stillExport` recipe. Reopening or copying a project
restores those values. Gallery, Files and Sharesheet destinations are not saved,
and restoring a project never starts an export. JPEG recipes are always opaque.

Schemas 1–5 open with the previous defaults (Match Preview, 1440, transparent
PNG). Schema 6 stored the still recipe; schema 7 also permits positioned screen
crop. Single-device edits still write version 7, including ordinary saves of
older files. A read alone writes nothing; on save the previous valid manifest
is copied byte for byte. Older builds refuse unsupported newer manifests instead of silently
dropping settings. Unknown recipe keys, opacity/format conflicts and any other
resolution are rejected without a partial write.

## Two-device persistence candidate (B14, private stage editor)

The original device and screen keep their existing top-level fields. An
explicit companion adds one device, finish, screen fit and optional private
media identity in schema 8. There is one fixed two-device layout contract; no
freeform transforms, text, video screen source, or background blob in this
format. Both slots may intentionally share exactly the same media identity, but
cannot attach conflicting metadata to the same hash. Private v8 JSON is written
in compact form and rejects duplicate keys or unknown fields. It is not a
portable import format.

Before transforming a committed single-device project, save verifies all
referenced blobs and atomically saves a private rollback record with the exact
previous primary and backup bytes. The current backup is still rotated
normally. After interruption, a retry reuses the archive only for the exact
same primary bytes and the original or already-rotated backup. A newer
single-device write causes the next migration to archive that newer primary
and backup instead. The successful migration record survives later v8 saves
and pins its original media until project deletion. Missing/corrupt originals and unreadable/future
manifests cannot start migration. A replacement changes only its target slot;
cleanup includes both slots, active backups, the migration archive and the
validated references in recovery drafts. Rollback must first preserve the v8
candidate; restoring the older JSON is not a downgrade of its companion data.

The current one-device renderer/editor refuses to open such a scene rather than
rendering or exporting only the first device. The separate stage editor can
create a new named v8 document without migrating any single-device project.
It accepts per-slot images and shows a fixed-front still preview. Before
extending it into the main editor or export, verify independent screen-slot
ownership across undo, recreation, process death and decoded PNG export.
Test cancellation/retry and that the source and prior file remain intact.

## Portable project proposal

Room could index project ID/title/modified time and export history; canonical
scene JSON plus managed asset files would support versioning. Proposed portable `.androidmocks` ZIP contains `project.json`, `media/`, optional `models/`, and `manifest.json` with SHA-256 and rights metadata. Export portable package is explicit and warns it contains original user media.

## Schema v1 proposal

`schemaVersion` integer, UUID `projectId`, `scene` camera/background/lights/entities, `timeline` durationUs/tracks, `media` stable IDs/hashes/relative paths, `exportDefaults`. Units: meters, quaternion xyzw, integer microseconds, explicit color space. Entity IDs stable across edits. JSON must reject nonfinite values and invalid references. Do not serialize Android URI grants as portable paths. Store local references only in app-private project index.

## Safety and durability

Each private manifest is written to a temporary file, file-synced, and atomically
renamed. Archive, backup, and primary are separate renames. This covers
process interruption at those boundaries, not guaranteed power-loss durability
of directory entries; the parent directory is not explicitly synced.

Preserve the last valid revision and reconcile the index on startup. Migration copies original before transformation; unsupported newer schema opens read-only or fails with clear message, never destructive downgrade. ZIP import rejects absolute paths, `..`, symlinks, duplicates, oversized entries, decompression bombs and external URLs. Proposed limits: 500 MiB compressed, 1 GiB total extracted, 1000 entries, bounded ratio; refine with device testing. Verify hashes before commit and clean staging on failure.

## Acceptance

Round-trip semantic equality, migration fixture, process-kill recovery, missing media relink, corrupted archive and path traversal rejection. No source media leaves app storage without user action.

## Three-device Stage (v9)

v9 has the same canonical top-level fields as v8 plus the required `stageThird` object. Its keys and validated media reference match `stageCompanion`. A third slot requires a second slot. All references with the same digest must have identical metadata; collection sees the three slots in committed and backup manifests.

Create a new v9 Stage or explicitly copy a reviewed v8 Stage to a new project ID. The copy is promoted as a new project only after validation, with a separate manifest and revision. The v8 source, backup and any archived older generation are never changed. Do not edit v8 into v9 in place, and do not let a writer drop the third slot to downgrade v9. v8 and older encodings are unchanged. A writer too old to read v9 must report an unsupported project; it must not recover a v8 backup over a valid v9 primary.

The third device uses a separate lower stage position, owns its model and texture, and uses the same verified local photo and PNG render path. No motion format, public video support, or new media permission was introduced.

## Stage Cinema (v10/v11)

A Cinema copy writes v10: the Stage fields plus a required `stageCinema` object with `start` and `end` light/blur keyframes, a named easing curve shared with Studio motion, and a positive bounded `durationMs`. The `stageThird` field is explicitly null for a two-device Cinema copy and otherwise retains its full v9 slot identity. Blur values are integer percentages. A Stage timeline is independent of the camera timeline; it never edits camera duration, poses or motion.

Continuous transitions still write byte-compatible v10, including the motion tempo presets that use a positive duration. An explicit Hard cut writes v11 with the same fields, exactly integer `durationMs: 0` and `easing: "LINEAR"`. A v10 manifest cannot use a zero duration, and v11 never accepts a blend or an ignored nonlinear curve. Opening with a reader that supports only v10 refuses v11 instead of silently approximating the cut. Cinema offers separate Before cut and After cut previews, rather than showing an invented elapsed time. Both preview and export sample the same endpoint: normalized marks 0–49 show Before, and 50–100 show After. Choosing another tempo explicitly returns to an interpolated v10 track without changing either look or any device/media reference.

Create Cinema as a new project ID from the exact reviewed v8/v9 Stage. The original, backup and archives remain untouched. A saved Cinema project cannot replace its manifest with one that omits the Cinema track, and an older app must refuse the future schema. Earlier versions keep their existing encodings.

The editor can review five points along the transition. The actual Filament light, reflections and opaque lens pass use the same eased sample for the visible preview and the chosen PNG frame. Gallery export remains a still; there is no public video export or new network permission.

## Directional Cinema lighting (v12)

When a Cinema keyframe has a custom light direction, v12 writes `direction` on both keyframes: null keeps the selected preset direction, or a two-number array stores azimuth (-180 to 180 degrees) and elevation (5 to 85 degrees). Preset color and intensity are unchanged. Custom directions interpolate along the shortest azimuth arc. Projects without custom directions still write the original schema for their feature set.

The same schema stores a top-level `lightDirection` for Stage. `stageCinema` is null for ordinary Stage projects. Selecting a Stage lighting preset clears the custom direction. Cinema copies preserve the Stage direction in both initial keyframes.
