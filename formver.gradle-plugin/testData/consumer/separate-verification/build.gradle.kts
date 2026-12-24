plugins {
    kotlin("multiplatform")
    id("org.jetbrains.kotlin.formver") apply false
}

if (providers.gradleProperty("verify").isPresent) apply(from = "verification.gradle")

kotlin {
    jvm()
    linuxX64 { binaries.executable { entryPoint = "main" } }
    sourceSets.commonMain {
        dependencies { implementation("org.jetbrains.kotlin.formver:formver.annotations-multiplatform:0.1.0-SNAPSHOT") }
    }
}
