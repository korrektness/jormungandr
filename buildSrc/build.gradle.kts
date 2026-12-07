import org.gradle.kotlin.dsl.`kotlin-dsl`
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    `kotlin-dsl`
}

gradlePlugin {
    plugins.register("sourceLayout") {
        id = "formver.source-layout"
        implementationClass = "FormverSourceLayoutPlugin"
    }
}

val selfCheckDirectory = providers.environmentVariable("FORMVER_SELF_CHECK_DIR")
val selfCheckProject = providers.environmentVariable("FORMVER_SELF_PROJECT")
val selfCheck = selfCheckDirectory.isPresent && (!selfCheckProject.isPresent || selfCheckProject.get() == ":buildSrc")
val captureInputs = providers.environmentVariable("FORMVER_INPUTS_DIR").isPresent
if (captureInputs || selfCheck) {
    val output = if (selfCheck) "build/self-verification" else "build/input-capture"
    layout.buildDirectory.set(layout.projectDirectory.dir(output))
    val kotlinVersion = libs.versions.kotlin.get()
    configurations.matching { it.name == "kotlinCompilerClasspath" || it.name.startsWith("kotlinCompilerPluginClasspath") }
        .configureEach {
            resolutionStrategy.force(
                "org.jetbrains.kotlin:kotlin-compiler-embeddable:$kotlinVersion",
                "org.jetbrains.kotlin:kotlin-sam-with-receiver-compiler-plugin-embeddable:$kotlinVersion",
                "org.jetbrains.kotlin:kotlin-assignment-compiler-plugin-embeddable:$kotlinVersion",
                "org.jetbrains.kotlin:kotlin-scripting-compiler-embeddable:$kotlinVersion",
                "org.jetbrains.kotlin:kotlin-scripting-compiler-impl-embeddable:$kotlinVersion",
            )
        }
    tasks.named<KotlinCompile>("compileKotlin") {
        compilerOptions {
            languageVersion.set(KotlinVersion.KOTLIN_2_2)
            apiVersion.set(KotlinVersion.KOTLIN_2_2)
        }
    }
    if (selfCheck) {
        dependencies.add("compileOnly", files(file(selfCheckDirectory.get()).resolve("annotations.jar")))
        extra["formverSelfCompilation"] = ":buildSrc:compileKotlin"
        apply(from = "../gradle/verify-self.gradle")
    } else {
        extra["formverInputCompilation"] = ":buildSrc:compileKotlin"
        apply(from = "../gradle/production-kotlin-inputs.gradle")
    }
}
