import io.gitlab.arturbosch.detekt.Detekt
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.buildconfig)
    alias(libs.plugins.binary.compatibility.validator) apply false
    alias(libs.plugins.plugin.publish) apply false
    alias(libs.plugins.detekt)
}

val kotlinInputDirectory = providers.environmentVariable("FORMVER_INPUTS_DIR").map(::file)
val productionKotlinCompilations = sortedSetOf(":buildSrc:compileKotlin")
val prepareProductionKotlinInputs by tasks.registering(Copy::class) {
    val packaging = project(":formver.compiler-plugin")
    dependsOn(":formver.compiler-plugin:embeddableJar")
    from(provider { packaging.tasks.named<Jar>("embeddableJar").get().archiveFile.get() }) {
        rename { "compiler-plugin.jar" }
    }
    into(providers.gradleProperty("formverInputBootstrapDir").map(::file))
    doLast {
        destinationDir.resolve("expected.tsv").writeText(
            productionKotlinCompilations.joinToString("\n", prefix = "production-kotlin-v1\n", postfix = "\n"),
        )
    }
}
val captureProductionKotlinInputs by tasks.registering

val selfCheckDirectory = providers.environmentVariable("FORMVER_SELF_CHECK_DIR")
val selfCheckProject = providers.environmentVariable("FORMVER_SELF_PROJECT")
tasks.register<Copy>("prepareSelfVerification") {
    for ((projectPath, task, filename) in listOf(
        Triple(":formver.compiler-plugin", "embeddableJar", "compiler-plugin.jar"),
        Triple(":formver.annotations", "jar", "annotations.jar"),
    )) {
        dependsOn("$projectPath:$task")
        from(provider { project(projectPath).tasks.named<Jar>(task).get().archiveFile.get() }) {
            rename { filename }
        }
    }
    into(providers.gradleProperty("formverSelfBootstrapDir").map(::file))
    doLast {
        val solver = Z3Provisioning.z3Exe(gradle.gradleUserHomeDir, providers.environmentVariable("Z3_EXE").orNull)
        destinationDir.resolve("z3-path").writeText(solver.absolutePath)
    }
}

allprojects {
    pluginManager.withPlugin("org.jetbrains.kotlin.jvm") {
        val compilation = if (path == ":") ":compileKotlin" else "$path:compileKotlin"
        productionKotlinCompilations.add(compilation)
        if (selfCheckDirectory.isPresent && (!selfCheckProject.isPresent || selfCheckProject.get() == path)) {
            if (path != ":formver.annotations") dependencies.add("compileOnly", project(":formver.annotations"))
            extra["formverSelfCompilation"] = compilation
            apply(from = rootProject.file("gradle/verify-self.gradle"))
        }
        if (kotlinInputDirectory.isPresent) {
            extra["formverInputCompilation"] = compilation
            apply(from = rootProject.file("gradle/production-kotlin-inputs.gradle"))
            captureProductionKotlinInputs.configure { dependsOn(compilation) }
        }
    }
}

allprojects {
    group = "org.jetbrains.kotlin.formver"
    version = "0.1.0-SNAPSHOT"

    tasks.withType<AbstractArchiveTask>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }

    tasks.withType<KotlinCompile> {
        compilerOptions {
            freeCompilerArgs.add("-Xcontext-parameters")
        }
        inputs.property("incrementalCompilation", provider { incremental })
    }
}

subprojects {
    apply(plugin = "io.gitlab.arturbosch.detekt")

    detekt {
        buildUponDefaultConfig = true
        config.setFrom(rootProject.files("config/detekt/detekt.yml"))
    }

    tasks.withType<Detekt>().configureEach {
        jvmTarget = "21"
        // Project uses a custom layout (src/ instead of src/main/kotlin) — list the
        // source roots explicitly so detekt scans them. test-gen is not listed: it
        // contains only generated Java test runners (produced by generateTests),
        // which detekt does not analyze.
        setSource(
            files(
                "src",
                "test",
                "test-fixtures",
            ).filter { it.exists() }
        )
        include("**/*.kt")
        include("**/*.kts")
        exclude("**/build/**")
        reports {
            html.required.set(true)
            xml.required.set(true)
            sarif.required.set(false)
            md.required.set(false)
        }
    }
}
