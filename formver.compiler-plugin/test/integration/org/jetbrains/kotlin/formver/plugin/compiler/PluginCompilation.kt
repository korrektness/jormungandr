package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.cli.jvm.K2JVMCompiler
import java.io.File
import java.nio.file.Paths

private fun location(type: Class<*>) = Paths.get(type.protectionDomain.codeSource.location.toURI()).toString()

/**
 * Compiles [files] to [destination] in a compiler process that loads the plugin jar with [options], without a usable
 * Z3. The process keeps its caches under [scratch]. Returns its exit code and output.
 */
internal fun compileWithPlugin(
    scratch: File, files: List<File>, destination: File, options: List<String>, classpath: List<String>,
): Pair<Int, String> {
    val repository = File(System.getProperty("idea.home.path")).canonicalFile
    val compilerClasspath = System.getProperty("java.class.path").split(File.pathSeparator)
        .filterNot { File(it).canonicalFile.startsWith(repository) }
    val builder = ProcessBuilder(
        File(System.getProperty("java.home"), "bin/java").path, "-Xss30m",
        "-cp", compilerClasspath.joinToString(File.pathSeparator), K2JVMCompiler::class.java.name,
        "-no-stdlib", "-no-reflect", "-Xreport-all-warnings", "-Xuse-fir-lt=false",
        "-classpath", (listOf(location(KotlinVersion::class.java)) + classpath).joinToString(File.pathSeparator),
        "-d", destination.path,
        "-Xplugin=" + System.getProperty("formver.pluginJar"),
        *options.flatMap { listOf("-P", "plugin:org.jetbrains.kotlin.formver:$it") }.toTypedArray(),
        *files.map { it.path }.toTypedArray(),
    ).redirectErrorStream(true)
    builder.environment()["XDG_CACHE_HOME"] = scratch.resolve("compiler-cache").absolutePath
    builder.environment()["Z3_EXE"] = scratch.resolve("missing-z3").absolutePath
    val process = builder.start()
    val output = process.inputStream.bufferedReader().readText()
    return process.waitFor() to output
}
