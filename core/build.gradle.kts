// Platform-free core. Kept on plain Kotlin/JVM on purpose: it is unit-tested without Android and contract-tested
// against a real pinvr binary (scripts/contract-test.sh). Uses only java.* APIs available on Android minSdk 26.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

sourceSets {
    create("contractTest") {
        compileClasspath += sourceSets.main.get().output + sourceSets.test.get().compileClasspath
        runtimeClasspath += output + compileClasspath + sourceSets.test.get().runtimeClasspath
    }
}

dependencies {
    api(libs.kotlinx.serialization.json) // KeeperApi exposes JsonElement
    testImplementation(libs.junit)
}

configurations["contractTestImplementation"].extendsFrom(configurations.testImplementation.get())

tasks.register<Test>("contractTest") {
    description = "Runs against a live pinvr v0.6 (KEEPER_NVR_URL etc.); started by scripts/contract-test.sh."
    group = "verification"
    testClassesDirs = sourceSets["contractTest"].output.classesDirs
    classpath = sourceSets["contractTest"].runtimeClasspath
    outputs.upToDateWhen { false }
}
