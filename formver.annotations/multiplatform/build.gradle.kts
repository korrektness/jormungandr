import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("multiplatform")
    `maven-publish`
}

group = "org.jetbrains.kotlin.formver"
version = "0.1.0-SNAPSHOT"

kotlin {
    jvm { compilerOptions { jvmTarget.set(JvmTarget.JVM_1_8) } }
    iosArm64()
    iosSimulatorArm64()
    iosX64()
    linuxArm64()
    linuxX64()
    macosArm64()
    macosX64()
    mingwX64()

    sourceSets.commonMain { kotlin.srcDir("../src") }
}
