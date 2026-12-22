package org.jetbrains.kotlin.formver.plugin.services

import org.jetbrains.kotlin.formver.viper.VerificationResultCache
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ConversionResultCacheTest {
    @TempDir
    lateinit var root: Path

    private fun write(name: String, text: String): Path {
        val file = root.resolve(name)
        Files.createDirectories(file.parent)
        return Files.writeString(file, text)
    }

    private fun conversions(fixture: Path, test: () -> Unit = {}): Int {
        var calls = 0
        ConversionResultCache(
            VerificationResultCache(root.resolve("store")), listOf(root.resolve("plugin.jar"), root.resolve("classes")),
            listOf(root.resolve("support")),
        ).run(fixture) { calls++; test() }
        return calls
    }

    @Test
    fun `a pass is reused until one of its inputs changes`() {
        val fixture = write("data/loop.kt", "source")
        write("data/loop.viper.txt", "golden")
        write("plugin.jar", "plugin")
        write("classes/A.class", "class")
        write("support/specs/list.kt", "spec")
        assertEquals(1, conversions(fixture))
        write("data/loops.kt", "another fixture")
        assertEquals(0, conversions(fixture))

        val changes = listOf(
            "data/loop.kt" to "changed source", "data/loop.viper.txt" to "changed golden",
            "data/loop.trust.txt" to "added golden", "plugin.jar" to "changed plugin",
            "classes/A.class" to "changed class", "support/specs/list.kt" to "changed spec",
        )
        for ((name, text) in changes) {
            write(name, text)
            assertEquals(1, conversions(fixture), name)
            assertEquals(0, conversions(fixture), name)
        }
        Files.delete(root.resolve("data/loop.trust.txt"))
        assertEquals(1, conversions(fixture))
    }

    @Test
    fun `a failure is reported and not stored`() {
        val fixture = write("data/loop.kt", "source")
        assertFailsWith<AssertionError> { conversions(fixture) { throw AssertionError() } }
        assertEquals(1, conversions(fixture))
    }
}
