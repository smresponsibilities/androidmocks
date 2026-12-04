buildscript {
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
    }
}
plugins {
    id("com.android.application") version "9.3.1" apply false
    kotlin("jvm") apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}
allprojects {
    dependencyLocking { lockAllConfigurations() }
    // Gradle locking and failOnDynamicVersions/failOnChangingVersions
    // are mutually exclusive. Direct dependencies remain version-pinned;
    // reviewed lockfiles and dependency verification are the B01 exit gate.
}
