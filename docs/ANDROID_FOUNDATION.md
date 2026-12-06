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

## API 36 lint findings and scope

Run 47321949327 confirmed SDK 36 install, JVM test, Kotlin compile and APK assembly; OldTargetApi disappeared. Four remaining lint findings: two GradleDependency advisories, DataExtractionRules and MissingApplicationIcon. Add original vector launcher art and deny-by-default backup rules for cloud, device transfer and legacy backup. Keep allowBackup=false. Android backup behavior varies by platform/vendor; the XML and packaged manifest are checked, not a claim that every OEM transfer mechanism is verified. See [Android backup rules](https://developer.android.com/identity/data/autobackup).

The two line-local GradleDependency exceptions deliberately retain the known-compiling dependency pair while API 37 is unavailable. [Compose setup documentation](https://developer.android.com/develop/ui/compose/setup-compose-dependencies-and-compiler) states that Compose 1.12 requires compileSdk 37 and AGP 9. The exceptions are limited to version freshness, not correctness or security; do not add a global lint baseline, disable warnings-as-errors, or exempt unrelated checks. Reassess pins and remove exceptions during the coordinated SDK upgrade; security review of dependency versions and verified locks is still required for B01. All runtime lint, compile, JVM and emulator gates remain in force.

## Emulator recovery

Run 47327615947 passed all build/lint/privacy gates but was cancelled in the emulator step at the job deadline. Isolated API 26 run 47333521396 reproduced a concrete setup failure: emulator reported Unknown AVD name and missing .ini. This does not establish the exact cause of the original API 36 timeout. The permanent workflow now uses one explicit ANDROID_AVD_HOME for avdmanager and emulator, passes an explicit AVD data path, checks the .ini and config.ini and confirms emulator enumeration before boot. Both API 26 and API 36 run the same bounded smoke harness independently; each retains strict build, unit tests, lint and permission checks. Diagnostic uploads are attempted even on failure. The two API smoke results remain unverified until exact-head CI finishes.

Run 47336335373: API 26 shared AVD path was verified, emulator booted and installed the real APK; adb logcat -c failed on the main buffer before launch. API 36 failed the KVM accessibility check before AVD creation. Do not conflate these with app crashes. Replace the main-buffer clear with mandatory crash-buffer snapshots before and after both launches on a fresh isolated AVD; fail on fatal exceptions in either snapshot. Make KVM setup wait for udev and the character device, explicitly set the ephemeral runner device permissions, record diagnostics and require emulator acceleration check. No software fallback or weakened launch assertions. Both repaired runs are still required.
