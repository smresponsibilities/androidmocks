# Asset licensing

Apache-2.0 applies to repository code/docs, not automatically to third-party assets. Prefer original work and CC0 assets; CC-BY only after attribution review. Never ship noncommercial, editorial-only, no-derivatives or unknown-rights content. A download or public GitHub repository is not permission. Manufacturer logos, trade dress and device renders need separate assessment; use generic names and geometry until cleared.

## Manifest

`assets/licenses/manifest.json` lists every shipped asset with relative path, SHA-256, source URL or original-work record, creator, license identifier, redistribution decision and attribution. Empty manifest means no binary assets are approved. Preserve license text and required notices. HDR environments must be individually verified; do not infer rights from a search result. Fonts and icons need independent entries.

CI checks asset inventory and hashes. Human review verifies legal provenance and records evidence; machine checks cannot determine legal permission. Remove disputed material promptly, including release packages if needed. For independent models document modeling process and input sources. No copied PoseKit assets.

## Generated release asset identity

The separate `config/release-asset-provenance.json` inventory records expected generated assets with review-pending rights decisions. The existing `assets/licenses/manifest.json` remains the strict approval/hash ledger for checked-in binary assets; do not enter build-generated files into it. The Studio fast build emits exact release APK asset SHA-256 and source-record digests in `evidence/release-asset-provenance.json`; unexpected, missing or duplicate asset paths fail the build. These digests supplement the existing deterministic model and fixture checks, not replace them. Runtime Canvas demo and compiled vector resource are listed separately; dependency profile origins, actual upstream notices and redistribution decisions must still be reviewed. A source-record digest does not prove complete transitive provenance or rights.
