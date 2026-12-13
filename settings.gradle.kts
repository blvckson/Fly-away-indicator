pluginManagement {
    repositories {
        google()
        // Mirror Maven Central for plugin classpath dependencies as well as app dependencies.
        // Android Gradle Plugin resolves many transitive artifacts before project repositories
        // are configured, so this must be in pluginManagement.repositories.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Google-hosted mirror of Maven Central reduces transient 429 rate limits
        // on fresh GitHub-hosted emulator runners; Maven Central remains the fallback.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
    }
}
rootProject.name="FlyAwayIndicator"
include(":app")