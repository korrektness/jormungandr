package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.cli.common.ExitCode
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

@ExtendWith(PluginCompilerProvider::class)
internal class GhostCallErasureTest(private val compiler: PluginCompiler) {
    @TempDir
    lateinit var temp: File

    private fun compile(name: String, source: String, vararg classpath: File): File {
        val file = temp.resolve("$name.kt").apply { writeText("import org.jetbrains.kotlin.formver.plugin.*\n" + source.trimIndent()) }
        val classes = temp.resolve(name)
        val (exit, output) = compiler.compile(listOf(file), classes, listOf("verification_targets_selection=no_targets"),
            listOf(System.getProperty("annotationsRuntime.classpath")) + classpath.map { it.path })
        assertEquals(ExitCode.OK.code, exit, output)
        return classes
    }

    private fun mentioned(classes: File, type: String, vararg names: String): Set<String> {
        val content = classes.resolve("$type.class").readText(Charsets.ISO_8859_1)
        return names.filter { it in content }.toSet()
    }

    @Test
    fun `calls of verify, preconditions and lemmas are absent from bytecode, also across modules`() {
        val library = compile("Lemmas", """
            @Pure fun insideLemma(n: Int): Int = n
            @Lemma fun topLevelLemma(n: Int, m: Int = 0) {
                preconditions { n >= m }
                verify(insideLemma(n) >= m)
            }
            open class Owner<T> {
                @Lemma fun memberLemma(value: T) {}
            }
        """)
        assertEquals(setOf("topLevelLemma"), mentioned(library, "LemmasKt", "topLevelLemma", "preconditions", "verify"))
        val client = compile("Client", """
            class Derived : Owner<String>()
            @Pure fun argument(n: Int): Int = n
            @Pure fun executed(n: Int): Int = n
            @Lemma fun ownLemma(n: Int) {}
            class Limited(val n: Int) {
                init { preconditions { argument(n) == n } }
            }
        """ + """
            fun caller(n: Int, d: Derived): Int {
                preconditions { n >= 0 }
                topLevelLemma(argument(n))
                d.memberLemma("erasedLiteral")
                verify(argument(n) == n, forAll<Int> { it == it })
                val unit = verify(true)
                listOf(n).forEach { verify(argument(it) == it) }
                return executed(n)
            }
        """, library)
        assertEquals(setOf("executed", "caller"), mentioned(client, "ClientKt", "executed", "caller", "topLevelLemma", "LemmasKt",
            "memberLemma", "erasedLiteral", "verify", "forAll", "preconditions"))
        assertEquals(emptySet(), mentioned(client, "Limited", "argument", "preconditions"))
    }
}
