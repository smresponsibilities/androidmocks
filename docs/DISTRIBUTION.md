# Distribution

First publish source and documentation; do not advertise an APK before build and device gates pass. Later: signed GitHub release APKs with SHA-256, changelog and license notices; Google Play AAB with current target SDK and data safety disclosures; F-Droid feasibility based on source availability, dependency licenses and reproducible build constraints. Do not claim store acceptance or reproducibility until verified.

## Release checklist

- Review package identifier availability (`com.androidmocks.app` proposed), brand/trademark and store policies.
- Pin Gradle/SDK/dependencies; document clean build; protect signing keys and use separate debug signing.
- Verify artifact checksum, signature, install/upgrade, migration and offline flow.
- Publish synthetic screenshots, accurate feature claims, permissions, accessibility limitations and privacy policy.
- Maintain versionCode monotonicity, tagged revision and rollback plan; no private media or secrets in artifacts.

No paid distribution or publishing actions are part of this initial documentation milestone. Store policies are time-sensitive; recheck official rules at release.

## App Bundle packaging gate — 2026-12-08

2026-12-08 next gate: bundleRelease, SHA256-pinned Google bundletool 1.18.3 (official asset digest a099cfa1543f55593bc2ed16a70a7c67fe54b1747bb7301f37fdfd6d91028e29), validate AAB, require PAGE_ALIGNMENT_16K, build default split APK set with ephemeral audit signature, check every APK with existing ELF/zipalign gate and compare all native payload hashes against bundle. Preserve artifacts/checksums. No actual 16KB device or production signing claim.

Official reference: https://developer.android.com/guide/practices/page-sizes and https://github.com/google/bundletool/releases/tag/1.18.3. Run `adb shell getconf PAGE_SIZE` on a compatible device; require 16384 and actual installation/execution before hardware certification. A test signature is not a production upload key. The existing 4KB emulator matrix remains mandatory; no test is weakened.
