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
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    // SDK 37 is unavailable on the validated runner; isolated spike pin.
    //noinspection GradleDependency
    implementation("com.google.android.filament:filament-android:1.75.0")
    // SDK 37 is unavailable on the validated runner; isolated spike pin.
    //noinspection GradleDependency
    implementation("com.google.android.filament:gltfio-android:1.75.0")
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

val fixtureDirectory = layout.buildDirectory.dir("generated/fixtureAssets")
val fixtureSource = rootProject.layout.projectDirectory.file("scripts/generate_render_fixture.py")
val generateFixture by tasks.registering(Exec::class) {
    val output = fixtureDirectory.map { it.file("fixture.glb") }
    inputs.file(fixtureSource)
    outputs.file(output)
    workingDir(rootProject.projectDir)
    val python = providers.gradleProperty("fixturePython").orElse(
        if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) "python" else "python3"
    )
    commandLine(python.get(), fixtureSource.asFile.absolutePath, "--output", output.get().asFile.absolutePath)
    doFirst {
        output.get().asFile.parentFile.mkdirs()
        output.get().asFile.delete()
    }
}
android.sourceSets.getByName("main").assets.srcDir(fixtureDirectory)
tasks.named("preBuild").configure { dependsOn(generateFixture) }
