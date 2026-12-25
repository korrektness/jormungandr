package org.jetbrains.kotlin.formver.viper

import org.jetbrains.kotlin.formver.viper.errors.VerificationError
import org.junit.jupiter.api.io.TempDir
import viper.silver.ast.Assert
import viper.silver.ast.FalseLit
import viper.silver.ast.`NoInfo$`
import viper.silver.ast.`NoPosition$`
import viper.silver.ast.`NoTrafos$`
import viper.silver.verifier.errors
import viper.silver.verifier.reasons
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CancellationException
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class VerificationResultCacheTest {
    @TempDir
    lateinit var directory: Path

    private val failed = run {
        val pos = `NoPosition$`.`MODULE$`
        val info = `NoInfo$`.`MODULE$`
        val trafos = `NoTrafos$`.`MODULE$`
        val condition = FalseLit(pos, info, trafos)
        val error = errors.AssertFailed(Assert(condition, pos, info, trafos), reasons.AssertionFalse(condition), false)
        Verdict.Failed(listOf(VerificationError(error)))
    }

    @Test
    fun `hit returns stored success without invoking verifier`() {
        val cache = VerificationResultCache(directory)
        assertEquals(Verdict.Verified, cache.verify("program", "silicon-1", listOf("--timeout", "10")) { Verdict.Verified })
        assertEquals(Verdict.Verified, VerificationResultCache(directory).verify("program", "silicon-1", listOf("--timeout", "10")) {
            error("Verifier must not run on a hit")
        })
    }

    @Test
    fun `sampled and refreshed hits require agreement with fresh verification`() {
        VerificationResultCache(directory).verify("program", "version", emptyList()) { Verdict.Verified }
        val modes = listOf(
            VerificationResultCache(directory, coldSample = "86"),
            VerificationResultCache(directory, refresh = true),
        )
        modes.forEach { cache ->
            var calls = 0
            assertEquals(Verdict.Verified, cache.verify("program", "version", emptyList()) { calls++; Verdict.Verified })
            assertEquals(1, calls)
            val failure = assertFailsWith<IllegalStateException> {
                cache.verify("program", "version", emptyList()) { failed }
            }
            assertTrue(failure.message.orEmpty().contains("program"))
            val timedOut = Verdict.TimedOut(1)
            assertEquals(timedOut, cache.verify("program", "version", emptyList()) { timedOut })
        }
        assertEquals(Verdict.Verified, VerificationResultCache(directory, coldSample = "0").verify("program", "version", emptyList()) {
            error("This sample must leave the hit cached")
        })
    }

    @Test
    fun `program version and options changes miss`() {
        val cache = VerificationResultCache(directory)
        var calls = 0
        val verify = { calls++; Verdict.Verified }
        cache.verify("program", "silicon-1", listOf("a", "bc"), verify)
        cache.verify("changed program", "silicon-1", listOf("a", "bc"), verify)
        cache.verify("program", "silicon-2", listOf("a", "bc"), verify)
        cache.verify("program", "silicon-1", listOf("ab", "c"), verify)
        cache.verify("program", "silicon-1", listOf("bc", "a"), verify)
        assertEquals(5, calls)
    }

    @Test
    fun `failed and exceptional verification is never stored`() {
        val cache = VerificationResultCache(directory)
        repeat(2) { assertEquals(failed, cache.verify("program", "version", emptyList()) { failed }) }
        val timedOut = Verdict.TimedOut(1)
        assertEquals(timedOut, cache.verify("program", "version", emptyList()) { timedOut })
        assertFailsWith<CancellationException> {
            cache.verify("program", "version", emptyList()) { throw CancellationException() }
        }
        assertTrue(entries().isEmpty())
        assertEquals(Verdict.Verified, cache.verify("program", "version", emptyList()) { Verdict.Verified })
    }

    @Test
    fun `corrupt and misplaced entries reverify and report`() {
        val reports = directory.resolve("reports")
        val cache = VerificationResultCache(directory, reports)
        cache.verify("program", "version", emptyList()) { Verdict.Verified }
        val entry = entries().single()
        assertEquals(entry.fileName.toString().take(2), entry.parent.fileName.toString())
        val valid = Files.readAllBytes(entry)
        Files.write(entry, byteArrayOf(0, 1, 2))
        var calls = 0
        assertEquals(Verdict.Verified, cache.verify("program", "version", emptyList()) { calls++; Verdict.Verified })
        assertEquals(1, calls)
        Files.write(entry, valid)
        cache.verify("other program", "version", emptyList()) { Verdict.Verified }
        val other = entries().single { it != entry }
        Files.write(other, valid)
        assertEquals(failed, cache.verify("other program", "version", emptyList()) { calls++; failed })
        assertEquals(2, calls)
        assertFalse(Files.exists(other))
        Files.list(reports).use { files ->
            assertEquals(2L, files.filter { Files.readString(it).contains("\tcorrupt\t") }.count())
        }
    }

    @Test
    fun `concurrent writers publish complete entries`() {
        OrderedVerificationExecutor(2).use { executor ->
            val barrier = java.util.concurrent.CyclicBarrier(2)
            assertEquals(listOf<Verdict>(Verdict.Verified, Verdict.Verified), executor.map(listOf(1, 2)) {
                VerificationResultCache(directory).verify("program", "version", emptyList()) {
                    barrier.await()
                    Verdict.Verified
                }
            })
        }
        assertEquals(Verdict.Verified, VerificationResultCache(directory).verify("program", "version", emptyList()) { error("Expected hit") })
        assertEquals(1, entries().size)
    }

    private fun entries(): List<Path> = Files.walk(directory).use { files ->
        files.filter { it.toString().endsWith(".success") }.toList()
    }

    @Test
    fun `hit refreshes old entry but leaves recent entry untouched`() {
        val now = Instant.parse("2026-01-03T00:00:00Z")
        val cache = VerificationResultCache(directory, clock = Clock.fixed(now, ZoneOffset.UTC))
        cache.verify("program", "version", emptyList()) { Verdict.Verified }
        val entry = entries().single()
        val recent = FileTime.from(now.minusSeconds(60))
        Files.setLastModifiedTime(entry, recent)
        cache.verify("program", "version", emptyList()) { error("Expected hit") }
        assertEquals(recent, Files.getLastModifiedTime(entry))
        Files.setLastModifiedTime(entry, FileTime.from(now.minusSeconds(2 * 86400)))
        cache.verify("program", "version", emptyList()) { error("Expected hit") }
        assertEquals(FileTime.from(now), Files.getLastModifiedTime(entry))
        Files.setLastModifiedTime(entry, FileTime.from(now.minusSeconds(2 * 86400)))
        val pruningClock = object : Clock() {
            override fun getZone() = ZoneOffset.UTC
            override fun withZone(zone: java.time.ZoneId): Clock = this
            override fun instant(): Instant {
                Files.deleteIfExists(entry)
                return now
            }
        }
        assertEquals(Verdict.Verified, VerificationResultCache(directory, clock = pruningClock).verify("program", "version", emptyList()) {
            error("Pruning after read must not discard the hit")
        })
        assertFalse(Files.exists(entry))
    }

    @Test
    fun `module content and relative class names invalidate cached success`() {
        val classes = directory.resolve("classes")
        Files.createDirectories(classes)
        val type = classes.resolve("Verifier.class")
        Files.write(type, byteArrayOf(1))
        val cache = VerificationResultCache(directory)
        var calls = 0
        fun verify() = cache.verify("program", VerificationResultCache.artifactDigest(classes), emptyList()) { calls++; Verdict.Verified }
        verify()
        verify()
        assertEquals(1, calls)
        Files.write(type, byteArrayOf(2))
        verify()
        Files.move(type, classes.resolve("Renamed.class"))
        verify()
        assertEquals(3, calls)
    }

    @Test
    fun `jar digest ignores conversion modules and covers every other entry`() {
        val base = mapOf(
            "org/jetbrains/kotlin/formver/viper/SiliconFrontend.class" to "a",
            "org/jetbrains/kotlin/formver/core/conversion/Converter.class" to "a",
            "viper/silicon/Silicon.class" to "a",
            "preamble.smt2" to "a",
            "META-INF/core.kotlin_module" to "a",
            "external-specs/Strings.kt" to "a",
        )
        fun digest(entries: Map<String, String>, time: Long = 0): String {
            val jar = Files.createTempFile(directory, "plugin", ".jar")
            JarOutputStream(Files.newOutputStream(jar)).use { output ->
                entries.forEach { (name, content) ->
                    output.putNextEntry(JarEntry(name).apply { setTime(time) })
                    output.write(content.toByteArray())
                }
            }
            return VerificationResultCache.artifactDigest(jar)
        }
        val expected = digest(base)
        val covered = base.keys.filter { digest(base + (it to "b")) != expected }
        assertEquals(
            listOf(
                "org/jetbrains/kotlin/formver/viper/SiliconFrontend.class", "viper/silicon/Silicon.class", "preamble.smt2",
            ),
            covered,
        )
        assertEquals(expected, digest(base.entries.reversed().associate { it.toPair() }, time = 1_000_000_000_000))
        assertNotEquals(expected, digest(base + ("org/jetbrains/kotlin/formver/unlisted/New.class" to "a")))
    }

    @Test
    fun `a rewritten file gets the digest of its new content`() {
        val file = directory.resolve("z3")
        Files.write(file, byteArrayOf(1))
        val first = VerificationResultCache.currentFileDigest(file)
        assertEquals(first, VerificationResultCache.currentFileDigest(file))
        Files.write(file, byteArrayOf(1, 2))
        assertEquals(VerificationResultCache.fileDigest(file), VerificationResultCache.currentFileDigest(file))
        assertNotEquals(first, VerificationResultCache.currentFileDigest(file))
    }
}
