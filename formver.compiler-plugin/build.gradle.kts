import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
    kotlin("jvm")
    `java-test-fixtures`
    id("com.github.gmazzo.buildconfig")
    idea
    id("maven-publish")
    alias(libs.plugins.shadow)
}

sourceSets {
    main {
        java.setSrcDirs(listOf<String>())
        resources.setSrcDirs(listOf<String>())
    }
    testFixtures {
        java.setSrcDirs(listOf("test-fixtures"))
    }
    test {
        java.setSrcDirs(listOf("build/generated/test-gen"))
        resources.setSrcDirs(listOf("testData", "test-resources"))
    }
}

// Handwritten tiers share the fixture libraries, but discovery is rooted in each tier's own output.
val handwrittenTiers = listOf("unit", "integration").associateWith { tier ->
    sourceSets.create(tier) {
        java.setSrcDirs(listOf("test/$tier"))
        resources.setSrcDirs(listOf("test-resources"))
        compileClasspath += sourceSets.main.get().output
        runtimeClasspath += sourceSets.main.get().output
    }.also { sources ->
        configurations[sources.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
        configurations[sources.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())
        dependencies.add(sources.implementationConfigurationName, dependencies.testFixtures(project(":formver.compiler-plugin")))
    }
}
idea {
    module.generatedSourceDirs.add(projectDir.resolve("build/generated/test-gen"))
}

val annotationsRuntimeClasspath: Configuration by configurations.creating { isTransitive = false }

dependencies {
    implementation(project(":formver.compiler-plugin:core")) { isTransitive = false }
    implementation(project(":formver.compiler-plugin:uniqueness")) { isTransitive = false }
    implementation(project(":formver.compiler-plugin:viper")) { isTransitive = true }
    implementation(project(":formver.compiler-plugin:cli")) { isTransitive = false }
    implementation(project(":formver.compiler-plugin:plugin")) { isTransitive = false }
    implementation(project(":formver.compiler-plugin:locality")) { isTransitive = false }
    implementation(project(":formver.compiler-plugin:facts")) { isTransitive = false }
    implementation(project(":formver.common")) { isTransitive = false }
    // The compiler that loads the plugin provides these classes.
    compileOnly(kotlin("compiler"))

    testFixturesApi(kotlin("test-junit5"))
    testFixturesApi(kotlin("compiler-internal-test-framework"))
    testFixturesApi(kotlin("compiler"))
    testFixturesImplementation(project(":formver.common"))
    testFixturesImplementation(project(mapOf("path" to ":formver.test-runner", "configuration" to "bridgeElements")))
    testFixturesImplementation(project(":formver.compiler-plugin:plugin"))
    testFixturesApi(project(":formver.compiler-plugin:viper"))
    testFixturesApi(libs.viper.silicon)
    testFixturesImplementation(project(":formver.compiler-plugin:core"))
    testFixturesImplementation(project(":formver.compiler-plugin:locality"))
    testFixturesImplementation(project(":formver.compiler-plugin:uniqueness"))

    annotationsRuntimeClasspath(project(":formver.annotations"))

    testImplementation(project(":formver.compiler-plugin:plugin"))
    testImplementation(project(":formver.compiler-plugin:locality"))
    testImplementation(project(":formver.common"))
    testImplementation(project(":formver.compiler-plugin:uniqueness"))
    testRuntimeOnly(project(":formver.compiler-plugin:core"))
    testRuntimeOnly(project(":formver.compiler-plugin:viper"))

    // Dependencies required to run the internal test framework.
    testRuntimeOnly(libs.junit4)
    testRuntimeOnly(kotlin("reflect"))
    testRuntimeOnly(kotlin("test"))
    testRuntimeOnly(kotlin("script-runtime"))
    testRuntimeOnly(kotlin("annotations-jvm"))
}

buildConfig {
    useKotlinOutput {
        internalVisibility = true
    }

    packageName(group.toString())
}

// Gradle properties passed on to the tests as system properties of the same name. They select what a run does, so
// the persistent test runner sets them per request, as it does the test mode.
val forwardedProperties = listOf(
    "kotlin.test.update.test.data", "formver.recordOutcomes", "formver.vacuityReport", "formver.verificationJobs",
)

/** The properties that select and configure the result cache, passed on to the fixture tests only. */
val resultCacheProperties = listOf(
    "formver.verificationCacheDirectory", "formver.verificationCacheReport",
    "formver.verificationCacheRefresh", "formver.verificationColdSample",
)

/** Passes the Gradle properties [names] that are set on to the tests as system properties. */
fun Test.forwardProperties(names: List<String>) = names.forEach { property ->
    project.findProperty(property)?.let { systemProperty(property, it) }
}

fun Test.configureFormverTest() {
    dependsOn(annotationsRuntimeClasspath)

    useJUnitPlatform()
    workingDir = rootDir

    val annotationsClasspath: FileCollection = annotationsRuntimeClasspath
    val repository = rootDir.path
    inputs.files(annotationsClasspath).withPropertyName("annotationsRuntimeClasspath")
        .withNormalizer(ClasspathNormalizer::class)
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        listOf("-DannotationsRuntime.classpath=${annotationsClasspath.asPath}", "-Didea.home.path=$repository")
    })

    // Properties required to run the internal test framework.
    setLibraryProperty("org.jetbrains.kotlin.test.kotlin-stdlib", "kotlin-stdlib")
    setLibraryProperty("org.jetbrains.kotlin.test.kotlin-stdlib-jdk8", "kotlin-stdlib-jdk8")
    setLibraryProperty("org.jetbrains.kotlin.test.kotlin-reflect", "kotlin-reflect")
    setLibraryProperty("org.jetbrains.kotlin.test.kotlin-test", "kotlin-test")
    setLibraryProperty("org.jetbrains.kotlin.test.kotlin-script-runtime", "kotlin-script-runtime")
    setLibraryProperty("org.jetbrains.kotlin.test.kotlin-annotations-jvm", "kotlin-annotations-jvm")

    systemProperty("idea.ignore.disabled.plugins", "true")
    systemProperty("formver.testRun", "true")
    forwardProperties(forwardedProperties)

    jvmArgs = listOf("-Xss30M", "-Xmx3g", "-XX:MaxMetaspaceSize=512m")
}

/**
 * Configures a task that runs the generated fixture tests. `formver.conversionClasspath` names the code and libraries
 * that a stored conversion result depends on, without the generated runners and the copied testData.
 */
fun Test.configureFixtureTest() {
    configureFormverTest()
    forwardProperties(resultCacheProperties)
    val classpath = files(sourceSets.test.get().runtimeClasspath - sourceSets.test.get().output, annotationsRuntimeClasspath)
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Dformver.conversionClasspath=${classpath.asPath}") })
}

// Silicon reads Z3_EXE as the path of the Z3 binary.
fun Test.provideZ3() {
    val gradleUserHome = gradle.gradleUserHomeDir
    val z3ExeEnv = providers.environmentVariable("Z3_EXE").orNull
    inputs.property("z3Version", Z3Provisioning.VERSION)
    z3ExeEnv?.let(::File)?.takeIf { it.isAbsolute && it.isFile }?.let {
        inputs.file(it).withPropertyName("z3Exe").withPathSensitivity(PathSensitivity.NONE)
    }
    doFirst {
        (this as Test).environment("Z3_EXE", Z3Provisioning.z3Exe(gradleUserHome, z3ExeEnv).absolutePath)
    }
}

// Each declaration worker has two method provers and a main prover. The shared declaration executor bounds jobs
// across parallel tests. SILICON_PARALLEL_VERIFIERS overrides the per-job method worker count.
val siliconParallelVerifiers = providers.environmentVariable("SILICON_PARALLEL_VERIFIERS").orNull ?: "2"

fun Test.limitSiliconParallelism() {
    inputs.property("siliconParallelVerifiers", siliconParallelVerifiers)
    environment("SILICON_PARALLEL_VERIFIERS", siliconParallelVerifiers)
}

// ./gradlew test — normal mode (full verification)
tasks.test {
    configureFixtureTest()
    provideZ3()
    limitSiliconParallelism()
    systemProperty("formver.testMode", "FULL")
}

tasks.register<Test>("untilConversion") {
    description = "Runs until conversion"
    group = "verification"
    testClassesDirs = tasks.test.get().testClassesDirs
    classpath = tasks.test.get().classpath
    configureFixtureTest()
    systemProperty("formver.testMode", "CHECK_CONVERSION")
}

val integrationPluginJar by tasks.registering(ShadowJar::class) {
    archiveBaseName.set("${project.name}-integration")
    archiveClassifier.set("")
    destinationDirectory.set(layout.buildDirectory.dir("integration-plugin"))
    from(sourceSets.main.map { it.output })
    configurations.add(project.configurations.runtimeClasspath)
}

val handwrittenTests = handwrittenTiers.map { (tier, sources) ->
    val solver = tier == "integration"
    val test = tasks.register<Test>("${tier}Test") {
        description = "Runs the $tier handwritten tests"
        group = "verification"
        testClassesDirs = sources.output.classesDirs
        classpath = sources.runtimeClasspath
        configureFormverTest()
        if (solver) {
            provideZ3()
            limitSiliconParallelism()
            val pluginJar = integrationPluginJar.flatMap { it.archiveFile }
            inputs.file(pluginJar).withPropertyName("pluginJar").withNormalizer(ClasspathNormalizer::class)
            jvmArgumentProviders.add(CommandLineArgumentProvider {
                listOf("-Dformver.pluginJar=${pluginJar.get().asFile.path}")
            })
            inputs.dir("testData/support/libraries/portcheck").withPropertyName("portcheckSources")
                .withPathSensitivity(PathSensitivity.RELATIVE)
        }
    }
    registerTestRunnerSpec(
        test,
        sources.runtimeClasspath,
        sources.output.classesDirs,
        slot = "compiler-$tier",
        requestProperties = forwardedProperties,
        sharedLibraries = testRunnerSharedLibraries,
        environment = testRunnerEnvironment(providers) +
            (if (solver) mapOf("SILICON_PARALLEL_VERIFIERS" to siliconParallelVerifiers) else emptyMap()),
        provideZ3 = solver,
    )
    test
}

// Conversion mode compares the re-rendered expected markers, which full mode does not.
tasks.check { dependsOn("untilConversion", handwrittenTests) }

tasks.register<Test>("update") {
    description = "Runs conversion and verification iff conversion changed"
    group = "verification"
    testClassesDirs = tasks.test.get().testClassesDirs
    classpath = tasks.test.get().classpath
    configureFixtureTest()
    provideZ3()
    limitSiliconParallelism()
    systemProperty("formver.testMode", "UPDATE")
}

// One runner JVM serves all three tasks: they differ only in the test mode, which is set per request. Each spec
// provides Z3, so a conversion run and a verification run can share the JVM.
listOf(tasks.test, tasks.named<Test>("untilConversion"), tasks.named<Test>("update")).forEach { test ->
    registerTestRunnerSpec(
        test,
        sourceSets.test.get().runtimeClasspath,
        sourceSets.test.get().output.classesDirs,
        slot = "compiler",
        requestProperties = listOf("formver.testMode") + forwardedProperties + resultCacheProperties,
        sharedLibraries = testRunnerSharedLibraries,
        environment = testRunnerEnvironment(providers) + ("SILICON_PARALLEL_VERIFIERS" to siliconParallelVerifiers),
        provideZ3 = true,
    )
}

kotlin {
    compilerOptions {
        optIn.add("org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi")
        optIn.add("org.jetbrains.kotlin.ir.symbols.UnsafeDuringIrConstructionAPI")
    }
}

val generateTests by tasks.registering(JavaExec::class) {
    inputs.dir(layout.projectDirectory.dir("testData"))
        .withPropertyName("testData")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dir(layout.buildDirectory.dir("generated/test-gen"))
        .withPropertyName("generatedTests")

    classpath = sourceSets.testFixtures.get().runtimeClasspath
    mainClass.set("org.jetbrains.kotlin.formver.plugin.GenerateTestsKt")
    workingDir = rootDir
}

tasks.compileTestKotlin {
    dependsOn(generateTests)
}

fun Test.setLibraryProperty(propName: String, jarName: String) {
    val libraries = project.files(project.configurations.testRuntimeClasspath)
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        val path = libraries.files.find { """$jarName-\d.*jar""".toRegex().matches(it.name) }?.absolutePath
        if (path == null) emptyList() else listOf("-D$propName=$path")
    })
}

/**
 * This project has no classes of its own. Its jar is named apart from [shadowJar]'s, because the tests' class path
 * contains the path of this one, and a bundled plugin there would be loaded in place of the subprojects.
 */
tasks.jar {
    enabled = false
    archiveClassifier.set("unbundled")
}

// The jar for `kotlinc`, which runs the plugin against the plain compiler.
tasks.shadowJar {
    archiveClassifier.set("")
}

// Keep the plain jar for kotlinc and make a second jar for Gradle's embeddable compiler.
// That compiler renames library packages used in its API; rewrite the plugin's references
// to match. These are the two renamed packages referenced by the plugin.
val embeddableJar by tasks.registering(ShadowJar::class) {
    archiveBaseName.set("${project.name}-embeddable")
    archiveClassifier.set("")
    from(sourceSets.main.map { it.output })
    configurations.add(project.configurations.runtimeClasspath)
    relocate("com.intellij", "org.jetbrains.kotlin.com.intellij")
    relocate("kotlinx.collections.immutable", "org.jetbrains.kotlin.kotlinx.collections.immutable")
}

// `assemble` picks up shadowJar on its own, but not a hand-registered ShadowJar.
tasks.assemble {
    dependsOn(embeddableJar)
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            artifact(tasks.shadowJar)
        }
        create<MavenPublication>("embeddable") {
            artifactId = "${project.name}-embeddable"
            artifact(embeddableJar)
        }
    }
}
