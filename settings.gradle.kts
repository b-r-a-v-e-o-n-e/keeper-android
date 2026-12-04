pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Google's official mirror of Maven Central: used when Maven Central answers 429 Too Many Requests
        // (Gradle disables a repository after such an error and moves on to the next one).
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        // Guardian Project repo: fallback for tor-android/jtorctl versions not on Maven Central
        maven("https://raw.githubusercontent.com/guardianproject/gpmaven/master") {
            content { includeGroup("info.guardianproject") }
        }
    }
}

rootProject.name = "keeper-android"

include(":core")      // platform-free: API client, address/QR parsing, playback & schedule logic (JVM, unit + contract tests)
include(":transport") // Android: OkHttp engines per transport (DIRECT now; Tor = M3, Yggdrasil = M4)
include(":app")       // Android: Compose UI
