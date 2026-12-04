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
    repositories { google(); maven {
            // Google Cloud's documented Maven Central mirror.
            // https://docs.cloud.google.com/docs/buildpacks/java
            name = "GoogleCloudMavenCentral"
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
        }
    }
}
rootProject.name = "AndroidMocks"
include(":app", ":core-model")
