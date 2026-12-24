pluginManagement {
    val kotlinVersion = providers.gradleProperty("kotlinVersion").getOrElse("2.3.10")
    plugins {
        kotlin("multiplatform") version kotlinVersion
        id("org.jetbrains.kotlin.formver") version "0.1.0-SNAPSHOT"
    }
    repositories {
        mavenCentral()
        maven { url = uri(System.getProperty("formver.repo")) }
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        maven { url = uri(System.getProperty("formver.repo")) }
    }
}
rootProject.name = "separate-verification"
