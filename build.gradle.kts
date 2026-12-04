plugins {
    id("com.android.application") version "9.1.1" apply false
    kotlin("jvm") version "2.4.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20" apply false
}
allprojects {
    dependencyLocking { lockAllConfigurations() }
    // Gradle locking and failOnDynamicVersions/failOnChangingVersions
    // are mutually exclusive. Direct dependencies remain version-pinned;
    // reviewed lockfiles and dependency verification are the B01 exit gate.
}
