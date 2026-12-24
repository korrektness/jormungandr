pluginManagement {
    val kotlinVersion = providers.gradleProperty("kotlinVersion").getOrElse("2.3.10")
    plugins { kotlin("multiplatform") version kotlinVersion }
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories { mavenCentral() }
}

rootProject.name = "formver.annotations-multiplatform"
