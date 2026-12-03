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
    }
}

rootProject.name = "keeper-android"

include(":core")      // platform-free: API client, address/QR parsing, playback & schedule logic (JVM, unit + contract tests)
include(":transport") // Android: OkHttp engines per transport (DIRECT now; Tor = M3, Yggdrasil = M4)
include(":app")       // Android: Compose UI
