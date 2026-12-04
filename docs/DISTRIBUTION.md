# Distribution

First publish source and documentation; do not advertise an APK before build and device gates pass. Later: signed GitHub release APKs with SHA-256, changelog and license notices; Google Play AAB with current target SDK and data safety disclosures; F-Droid feasibility based on source availability, dependency licenses and reproducible build constraints. Do not claim store acceptance or reproducibility until verified.

## Release checklist

- Review package identifier availability (`com.androidmocks.app` proposed), brand/trademark and store policies.
- Pin Gradle/SDK/dependencies; document clean build; protect signing keys and use separate debug signing.
- Verify artifact checksum, signature, install/upgrade, migration and offline flow.
- Publish synthetic screenshots, accurate feature claims, permissions, accessibility limitations and privacy policy.
- Maintain versionCode monotonicity, tagged revision and rollback plan; no private media or secrets in artifacts.

No paid distribution or publishing actions are part of this initial documentation milestone. Store policies are time-sensitive; recheck official rules at release.
