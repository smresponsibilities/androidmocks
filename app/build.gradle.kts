plugins {
    id("com.android.application")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.androidmocks.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.androidmocks.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.0.1-dev"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { abortOnError = true; warningsAsErrors = true }
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":core-model"))
    // API 37/AGP 9 migration is blocked; keep the known-compiling baseline.
    //noinspection GradleDependency
    implementation(platform("androidx.compose:compose-bom:2025.05.01"))
    // Keep the tested Activity/Compose pairing until the coordinated upgrade.
    //noinspection GradleDependency
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
}
