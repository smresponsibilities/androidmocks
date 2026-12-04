# Android foundation (B01)

Initial compile-only development baseline, not the newest available toolchain: AGP 8.9.2, Gradle 8.11.1, JDK 17, Kotlin and Compose compiler plugin 2.1.21, Compose BOM 2025.05.01, compile/target SDK 36, min SDK 26. Versions chosen to minimize initial integration churn, not to establish current store compliance. Reassess target and dependencies before release.

References: [AGP compatibility](https://developer.android.com/build/releases/agp-8-9-0-release-notes), [Kotlin support](https://developer.android.com/build/kotlin-support), [Compose compiler setup](https://developer.android.com/develop/ui/compose/setup-compose-dependencies-and-compiler), [Gradle checksums](https://gradle.org/release-checksums/).

The upstream Gradle 8.11.1 wrapper scripts and JAR are copied from the official tagged repository; JAR checksum and distribution checksum are checked. Fixed dependency versions and dependency locking are enabled. Resolved lockfiles and verification metadata are not yet committed: generate in a trusted successful build, review all entries, and commit before B01 is marked complete. Do not generate checksums from untrusted inputs without review.

## Run

`./gradlew :core-model:test :app:lintDebug :app:assembleDebug` (Windows: `gradlew.bat`). Install SDK 36 and JDK 17 first. CI checks packaged permissions and launches the real APK twice on an API 36 emulator. Physical rendering tests remain a separate future gate. No mock renderer, device mesh or fake media editor is included.

## Remaining B01 gates

- Successful exact-head docs and Android CI; record logs.
- Generate and review dependency locks and verification metadata; rerun strictly.
- Confirm API 26 compatibility in a separate emulator or device run.
- M0 hardware spikes and B02 renderer decision remain open.

## CI recovery and SDK choice

Run 47321021434 resolved dependencies via Google's documented Central mirror, executed core-model:test, compiled Kotlin and assembled the debug APK, then failed strict lint with five findings (OldTargetApi was printed). Run 47321744010 failed before compilation because sdkmanager could not find platforms;android-37. Restore the previously compiling AGP 8.9.2 / Gradle 8.11.1 / Kotlin 2.1.21 toolchain and use API 36, supported from AGP 8.9.1 per the [official compatibility matrix](https://developer.android.com/build/releases/about-agp). The new workflow retains complete lint output, strict lint and every emulator gate. API 36 SDK/image availability and exact-head success remain unverified; no preview SDK or fake success. Dependency locks and verification metadata remain open. API 37 migration is deferred until an installable SDK and compatible toolchain are verified.
