# Android foundation (B01)

Initial compile-only development baseline, not the newest available toolchain: AGP 9.1.1, Gradle 9.3.1, JDK 17, Kotlin JVM and Compose compiler plugin 2.4.21, Compose BOM 2026.11.01, compile/target SDK 37, min SDK 26. Versions chosen to minimize initial integration churn, not to establish current store compliance. Reassess target and dependencies before release.

References: [AGP compatibility](https://developer.android.com/build/releases/agp-9-1-0-release-notes), [Kotlin support](https://developer.android.com/build/kotlin-support), [Compose compiler setup](https://developer.android.com/develop/ui/compose/setup-compose-dependencies-and-compiler), [Gradle checksums](https://gradle.org/release-checksums/).

The upstream Gradle 9.3.1 wrapper scripts and JAR are copied from the official tagged repository; JAR checksum and distribution checksum are checked. Fixed dependency versions and dependency locking are enabled. Resolved lockfiles and verification metadata are not yet committed: generate in a trusted successful build, review all entries, and commit before B01 is marked complete. Do not generate checksums from untrusted inputs without review.

## Run

`./gradlew :core-model:test :app:lintDebug :app:assembleDebug` (Windows: `gradlew.bat`). Install SDK 37 and JDK 17 first. CI checks packaged permissions and launches the real APK twice on an API 37 emulator. Physical rendering tests remain a separate future gate. No mock renderer, device mesh or fake media editor is included.

## Remaining B01 gates

- Successful exact-head docs and Android CI; record logs.
- Generate and review dependency locks and verification metadata; rerun strictly.
- Confirm API 26 compatibility in a separate emulator or device run.
- M0 hardware spikes and B02 renderer decision remain open.

## Toolchain migration

CI run 47321021434 reached Kotlin compilation, JVM test and APK assembly but failed strict lint (OldTargetApi and four additional issues not printed in the original log). Upgrade to API 37 with AGP/Gradle versions from the [official compatibility table](https://developer.android.com/build/releases/agp-9-1-0-release-notes), Kotlin/Compose compiler compatibility from [JetBrains](https://kotlinlang.org/docs/gradle-configure-project.html), and AGP [built-in Kotlin](https://developer.android.com/build/migrate-to-built-in-kotlin). The JVM-only core-model continues to use the JVM plugin. Compose and Activity use published stable versions. The new workflow emits the entire lint report on failure. Strict lint, JVM tests, permission audit and twice-launch smoke remain mandatory. API 37 emulator availability and exact-head build are not yet verified.
