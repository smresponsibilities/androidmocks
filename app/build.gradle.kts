import java.io.File
import org.gradle.process.ExecOperations
import javax.inject.Inject

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
// Optional maintainer-owned production signing. Never silently use a debug key.
// A partially configured environment is a hard error rather than an unsigned release.
val releaseSigningNames = listOf(
    "ANDROIDMOCKS_KEYSTORE_PATH", "ANDROIDMOCKS_KEYSTORE_PASSWORD",
    "ANDROIDMOCKS_KEY_ALIAS", "ANDROIDMOCKS_KEY_PASSWORD"
)
val releaseSigningValues = releaseSigningNames.associateWith {
    providers.environmentVariable(it).orNull
}
val releaseSigningRequested = releaseSigningValues.values.any { it != null }
if (releaseSigningRequested) {
    require(releaseSigningValues.values.all { !it.isNullOrBlank() }) {
        "Release signing requires all four ANDROIDMOCKS signing environment variables."
    }
}
val releaseKeystore = if (releaseSigningRequested) {
    File(releaseSigningValues.getValue("ANDROIDMOCKS_KEYSTORE_PATH")!!).also {
        require(it.isAbsolute && it.isFile && it.canRead()) {
            "Release signing requires a readable absolute keystore file path."
        }
        require(!it.canonicalFile.toPath().startsWith(rootProject.projectDir.canonicalFile.toPath())) {
            "Keep the production keystore outside the repository."
        }
    }
} else null

android {
    namespace = "com.androidmocks.app"
    compileSdk { version = release(37) }
    defaultConfig {
        applicationId = "com.androidmocks.app"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.0.1-dev"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    if (releaseKeystore != null) {
        signingConfigs.create("productionRelease") {
            storeFile = releaseKeystore
            storePassword = releaseSigningValues.getValue("ANDROIDMOCKS_KEYSTORE_PASSWORD")
            keyAlias = releaseSigningValues.getValue("ANDROIDMOCKS_KEY_ALIAS")
            keyPassword = releaseSigningValues.getValue("ANDROIDMOCKS_KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            if (releaseKeystore != null) signingConfig = signingConfigs.getByName("productionRelease")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    lint { abortOnError = true; warningsAsErrors = true }
}
dependencies {
    implementation(project(":core-model"))
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    implementation("com.google.android.filament:filament-android:1.81.1")
    implementation("com.google.android.filament:gltfio-android:1.81.1")
    // Keep Compose unchanged for isolated toolchain comparison.
    //noinspection GradleDependency
    implementation(platform("androidx.compose:compose-bom:2025.05.01"))
    // Keep the tested Activity/Compose pairing until the coordinated upgrade.
    //noinspection GradleDependency
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
}

abstract class GenerateFixtureAssets @Inject constructor(
    private val execOperations: ExecOperations
) : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val generator: RegularFileProperty

    @get:Input
    abstract val python: Property<String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val output = outputDirectory.file("fixture.glb").get().asFile
        output.parentFile.mkdirs()
        if (output.exists()) check(output.delete()) { "Cannot replace generated fixture" }
        execOperations.exec {
            commandLine(python.get(), generator.get().asFile.absolutePath, "--output", output.absolutePath)
        }
        check(output.isFile && output.length() > 0) { "Fixture generator produced no asset" }
    }
}

androidComponents {
    onVariants { variant ->
        val task = tasks.register<GenerateFixtureAssets>("generate${variant.name.replaceFirstChar { it.uppercaseChar() }}FixtureAssets") {
            generator.set(rootProject.layout.projectDirectory.file("scripts/generate_render_fixture.py"))
            python.set(providers.gradleProperty("fixturePython").orElse(
                if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) "python" else "python3"
            ))
        }
        checkNotNull(variant.sources.assets).addGeneratedSourceDirectory(
            task, GenerateFixtureAssets::outputDirectory
        )
    }
}

abstract class GenerateStudioAssets @Inject constructor(private val execOperations: ExecOperations) : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val scripts: ConfigurableFileCollection
    @get:Internal
    abstract val repository: DirectoryProperty
    @get:Input
    abstract val python: Property<String>
    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty
    @TaskAction
    fun generate() {
        val output = outputDirectory.get().asFile
        if (output.exists()) check(output.deleteRecursively())
        execOperations.exec {
            workingDir(repository.get().asFile)
            commandLine(python.get(), "-m", "scripts.generate_generic_devices", "--high-only", "--output-dir", output.absolutePath)
        }
        for (name in listOf("phone", "tablet", "slab")) check(output.resolve("$name-high.glb").length() in 1L..200_000L)
    }
}

androidComponents {
    onVariants { variant ->
        val task = tasks.register<GenerateStudioAssets>("generate${variant.name.replaceFirstChar { it.uppercaseChar() }}StudioAssets") {
            repository.set(rootProject.layout.projectDirectory)
            scripts.from(rootProject.file("scripts/generate_generic_devices.py"), rootProject.file("scripts/generate_render_fixture.py"), rootProject.file("scripts/generate_studio_probe.py"))
            python.set(providers.gradleProperty("fixturePython").orElse(
                if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) "python" else "python3"))
        }
        checkNotNull(variant.sources.assets).addGeneratedSourceDirectory(task, GenerateStudioAssets::outputDirectory)
    }
}
