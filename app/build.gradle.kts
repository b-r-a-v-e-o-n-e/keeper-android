plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "bg.keeper.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "bg.keeper.app" // placeholder - choose the real id before the first Play upload
        minSdk = 26                       // java.time without desugaring, notification channels (docs/architecture.md)
        targetSdk = 36                    // Play requirement since 2026-08-31
        versionCode = 4
        versionName = "0.5.0-ui"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // Tor and the Go Yggdrasil node ship native code per ABI: split so each phone downloads only its own.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    packaging {
        jniLibs { useLegacyPackaging = true } // tor-android executes libtor.so from the extracted native lib dir
    }
}

// Embedded Yggdrasil node, built from ../yggmobile with gomobile (scripts/build-yggmobile.sh, done by CI).
val yggAar = rootProject.file("app/libs/yggmobile.aar")
// Checked only when an app task actually runs, so `:core:test` works without the AAR.
tasks.named("preBuild") {
    val aar = yggAar
    doFirst {
        if (!aar.exists()) {
            throw GradleException(
                "app/libs/yggmobile.aar is missing: run scripts/build-yggmobile.sh (needs Go + Android NDK) - see README. " +
                    "In GitHub Actions this means .github/workflows/main.yml is an old version without the Yggdrasil step.",
            )
        }
    }
}

dependencies {
    implementation(project(":transport"))
    implementation(files(yggAar))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.process)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.ui)
    implementation(libs.biometric)
    implementation(libs.fragment)
    implementation(libs.zxing.embedded) // QR generation (BarcodeEncoder) + ZXing core decoder
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    implementation(libs.tor.android)
    implementation(libs.jtorctl)
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
}
