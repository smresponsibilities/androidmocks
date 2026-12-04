plugins {
    id("com.android.application") version "8.9.2" apply false
    kotlin("android") version "2.1.21" apply false
    kotlin("jvm") version "2.1.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.21" apply false
}
allprojects {
    dependencyLocking { lockAllConfigurations() }
    // Gradle locking and failOnDynamicVersions/failOnChangingVersions
    // are mutually exclusive. Direct dependencies remain version-pinned;
    // reviewed lockfiles and dependency verification are the B01 exit gate.
}
