package org.jetbrains.kotlin.formver.plugin.compiler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class CrossFileAttributionTest {
    @Test
    fun `a failure in another file's body is reported in both files at their own declarations`(@TempDir temp: File) {
        fun source(name: String, text: String) =
            temp.resolve(name).apply { writeText("import org.jetbrains.kotlin.formver.plugin.*\n$text") }
        val callers = source(
            "Callers.kt",
            "\n\n\nfun postcondition(): Int = wrong()\nfun purity(): Int = impure()\nfun claim() { verify(wrong() == 0) }\n",
        )
        val definitions = source(
            "Definitions.kt",
            "@Pure fun wrong(): Int { postconditions<Int> { r -> r == 1 }; return 0 }\n" +
                "class Slot(var v: Int)\n" +
                "@Pure fun impure(): Int { Slot(1).v = 2; return 0 }\n",
        )

        val compiler = PluginCompiler(System.getenv("Z3_EXE"))
        val output = try {
            compiler.compile(
                listOf(callers, definitions), temp.resolve("out"), emptyList(),
                listOf(System.getProperty("annotationsRuntime.classpath")), lightTree = true,
            ).second
        } finally {
            compiler.close()
        }

        val errors = Regex("""(\w+\.kt):(\d+):\d+: error""").findAll(output).map { it.groupValues[1] to it.groupValues[2].toInt() }
        assertEquals(
            listOf(
                "Callers.kt" to 5, "Callers.kt" to 6, "Callers.kt" to 7, "Callers.kt" to 7,
                "Definitions.kt" to 2, "Definitions.kt" to 4,
            ),
            errors.sortedWith(compareBy({ it.first }, { it.second })).toList(),
            output,
        )
    }
}
