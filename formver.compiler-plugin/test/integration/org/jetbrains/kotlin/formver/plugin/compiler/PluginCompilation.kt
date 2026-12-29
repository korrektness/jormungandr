package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.cli.jvm.K2JVMCompiler
import org.junit.jupiter.api.extension.ExtensionContext
import org.junit.jupiter.api.extension.ParameterContext
import org.junit.jupiter.api.extension.ParameterResolver
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Paths

private fun location(type: Class<*>) = Paths.get(type.protectionDomain.codeSource.location.toURI()).toString()

/**
 * A compiler process that loads the plugin jar and runs [z3], or has no usable Z3 without it. The tests of a run share the latter.
 */
internal class PluginCompiler(private val z3: String? = null) : ExtensionContext.Store.CloseableResource {
    private val scratch = Files.createTempDirectory("plugin-compiler").toFile()
    private val process = start()
    private val requests = DataOutputStream(process.outputStream.buffered())
    private val replies = DataInputStream(process.inputStream.buffered())

    private fun start(): Process {
        val repository = File(System.getProperty("idea.home.path")).canonicalFile
        val compilerClasspath = System.getProperty("java.class.path").split(File.pathSeparator)
            .filterNot { File(it).canonicalFile.startsWith(repository) }
        val builder = ProcessBuilder(
            File(System.getProperty("java.home"), "bin/java").path, "-Xss30m",
            "-cp", (compilerClasspath + location(PluginCompilerProcess::class.java)).joinToString(File.pathSeparator),
            PluginCompilerProcess::class.java.name,
        ).redirectError(ProcessBuilder.Redirect.INHERIT)
        builder.environment()["XDG_CACHE_HOME"] = scratch.resolve("compiler-cache").absolutePath
        builder.environment()["Z3_EXE"] = z3 ?: scratch.resolve("missing-z3").absolutePath
        return builder.start()
    }

    /** Compiles [files] to [destination] with the plugin [options]. Returns the compiler's exit code and output. */
    @Synchronized
    fun compile(
        files: List<File>, destination: File, options: List<String>, classpath: List<String>, lightTree: Boolean = false,
    ): Pair<Int, String> {
        val arguments = listOf(
            "-no-stdlib", "-no-reflect", "-Xreport-all-warnings", "-Xuse-fir-lt=$lightTree",
            "-classpath", (listOf(location(KotlinVersion::class.java)) + classpath).joinToString(File.pathSeparator),
            "-d", destination.path,
            "-Xplugin=" + System.getProperty("formver.pluginJar"),
        ) + options.flatMap { listOf("-P", "plugin:org.jetbrains.kotlin.formver:$it") } + files.map { it.path }
        requests.writeInt(arguments.size)
        arguments.forEach(requests::writeUTF)
        requests.flush()
        val exit = replies.readInt()
        return exit to String(replies.readNBytes(replies.readInt()))
    }

    override fun close() {
        requests.close()
        process.waitFor()
        scratch.deleteRecursively()
    }
}

/** Passes the [PluginCompiler] of the test run to the tests that ask for it. */
internal class PluginCompilerProvider : ParameterResolver {
    override fun supportsParameter(parameter: ParameterContext, context: ExtensionContext): Boolean =
        parameter.parameter.type == PluginCompiler::class.java

    override fun resolveParameter(parameter: ParameterContext, context: ExtensionContext): Any =
        context.root.getStore(ExtensionContext.Namespace.GLOBAL).getOrComputeIfAbsent(PluginCompiler::class.java)
}

/** Runs the compilations that a [PluginCompiler] requests on standard input until that input ends. */
internal object PluginCompilerProcess {
    @JvmStatic
    fun main(args: Array<String>) {
        val requests = DataInputStream(System.`in`.buffered())
        val replies = DataOutputStream(System.out.buffered())
        System.setOut(System.err)
        while (true) {
            val size = try {
                requests.readInt()
            } catch (_: EOFException) {
                return
            }
            val arguments = Array(size) { requests.readUTF() }
            val output = ByteArrayOutputStream()
            val exit = K2JVMCompiler().exec(PrintStream(output, true), *arguments)
            replies.writeInt(exit.code)
            replies.writeInt(output.size())
            output.writeTo(replies)
            replies.flush()
        }
    }
}
