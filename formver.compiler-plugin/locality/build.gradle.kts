plugins {
    kotlin("jvm")
    `java-test-fixtures`
    id("com.github.gmazzo.buildconfig")
    idea
}

sourceSets {
    main {
        java.srcDirs("src")
        resources.srcDir("resources")
    }
    testFixtures {
        java.setSrcDirs(listOf("test-fixtures"))
    }
    test {
        java.setSrcDirs(listOf("test", "build/generated/test-gen"))
        resources.setSrcDirs(listOf("testData"))
    }
}

dependencies {
    compileOnly(kotlin("compiler"))
    compileOnly(libs.kotlinx.collections.immutable)
    testFixturesApi(kotlin("test-junit5"))
    testFixturesApi(kotlin("compiler-internal-test-framework"))
    testFixturesApi(kotlin("compiler"))
    testFixturesApi(project(":formver.common"))
    implementation(project(":formver.common"))
    implementation(project(":formver.compiler-plugin:facts"))
    implementation(project(":formver.annotations"))


    testRuntimeOnly(libs.junit4)
    testRuntimeOnly(kotlin("reflect"))
    testRuntimeOnly(kotlin("test"))
    testRuntimeOnly(kotlin("script-runtime"))
    testRuntimeOnly(kotlin("annotations-jvm"))
}

idea {
    module.generatedSourceDirs.add(projectDir.resolve("build/generated/test-gen"))
}

fun Test.configureFormverTest() {

    useJUnitPlatform()
    workingDir = rootDir


    // Properties required to run the internal test framework.
    setLibraryProperty("org.jetbrains.kotlin.test.kotlin-stdlib", "kotlin-stdlib")
    setLibraryProperty("org.jetbrains.kotlin.test.kotlin-stdlib-jdk8", "kotlin-stdlib-jdk8")
    setLibraryProperty("org.jetbrains.kotlin.test.kotlin-reflect", "kotlin-reflect")
    setLibraryProperty("org.jetbrains.kotlin.test.kotlin-test", "kotlin-test")
    setLibraryProperty("org.jetbrains.kotlin.test.kotlin-script-runtime", "kotlin-script-runtime")
    setLibraryProperty("org.jetbrains.kotlin.test.kotlin-annotations-jvm", "kotlin-annotations-jvm")

    systemProperty("idea.ignore.disabled.plugins", "true")

    val repository = rootDir.path
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Didea.home.path=$repository") })

    project.findProperty("kotlin.test.update.test.data")?.let {
        systemProperty("kotlin.test.update.test.data", it)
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

// Run locality checks
tasks.test {
    configureFormverTest()
}

registerTestRunnerSpec(
    tasks.test,
    sourceSets.test.get().runtimeClasspath,
    sourceSets.test.get().output.classesDirs,
    slot = "locality",
    requestProperties = listOf("kotlin.test.update.test.data"),
    sharedLibraries = testRunnerSharedLibraries,
    environment = testRunnerEnvironment(providers),
    provideZ3 = false,
)

fun Test.setLibraryProperty(propName: String, jarName: String) {
    val libraries = project.files(project.configurations.testRuntimeClasspath)
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        val path = libraries.files.find { """$jarName-\d.*jar""".toRegex().matches(it.name) }?.absolutePath
        if (path == null) emptyList() else listOf("-D$propName=$path")
    })
}
