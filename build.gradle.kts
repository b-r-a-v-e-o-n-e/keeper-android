plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
// Lint runs outside Gradle for now (ktlint CLI in CI, see .github/workflows/main.yml): a lint plugin version that does
// not load with Kotlin 2.3 / AGP 9 must not block the first APK build. Detekt comes back once the build is green.
