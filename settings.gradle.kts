pluginManagement {
    repositories {
        google()
        maven {
            // Google Cloud's documented Maven Central mirror.
            // https://docs.cloud.google.com/docs/buildpacks/java
            name = "GoogleCloudMavenCentral"
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // Restrict this group to canonical Central: the mirror returned 404 for 1.81.1.
        // Keep all other dependencies on their existing repositories.
        exclusiveContent {
            forRepository { mavenCentral() }
            filter { includeGroup("com.google.android.filament") }
        }
        google()
        maven {
            // Google Cloud's documented Maven Central mirror.
            // https://docs.cloud.google.com/docs/buildpacks/java
            name = "GoogleCloudMavenCentral"
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
        }
    }
}
rootProject.name = "AndroidMocks"
include(":app", ":core-model")
