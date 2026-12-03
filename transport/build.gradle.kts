plugins {
    alias(libs.plugins.android.library)
    // AGP 9 compiles Kotlin itself (built-in Kotlin); no org.jetbrains.kotlin.android plugin.
}

android {
    namespace = "bg.keeper.transport"
    compileSdk = 37
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core"))
    api(libs.okhttp)
    api(libs.kotlinx.coroutines.android)
    // M3: implementation("info.guardianproject:tor-android:${libs.versions.tor.android.get()}")
    // M4: embedded Yggdrasil (yggstack-derived AAR built with gomobile) - see docs/transports.md
    testImplementation(libs.junit)
}
