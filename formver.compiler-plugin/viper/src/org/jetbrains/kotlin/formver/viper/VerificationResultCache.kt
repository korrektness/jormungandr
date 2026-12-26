package org.jetbrains.kotlin.formver.viper

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.jar.JarFile

/** Stores only successful verification outcomes; failures require current source metadata. */
class VerificationResultCache(
    private val directory: Path,
    private val reportDirectory: Path? = null,
    private val clock: Clock = Clock.systemUTC(),
    private val refresh: Boolean = false,
    private val coldSample: String? = null,
) {
    fun verify(program: String, version: String, options: List<String>, verify: () -> Verdict): Verdict {
        val format = "formver-verification-success-v2"
        val key = fingerprint(listOf(format, program, version) + options)
        val shard = directory.resolve(key.take(2))
        val entry = shard.resolve("$key.success")
        val expected = "$format\n$key\nsuccess\n".toByteArray(Charsets.UTF_8)
        val stored = try {
            Files.readAllBytes(entry)
        } catch (_: NoSuchFileException) {
            null
        }
        val valid = stored?.contentEquals(expected) == true
        val sampled = coldSample?.let {
            fingerprint(listOf(key, it)).take(SAMPLE_HASH_DIGITS).toLong(HEX_RADIX) < SAMPLE_THRESHOLD
        } == true
        if (stored != null) {
            if (valid && !refresh && !sampled) {
                try {
                    if (Duration.between(Files.getLastModifiedTime(entry).toInstant(), clock.instant()).toDays() >= 1) {
                        Files.setLastModifiedTime(entry, FileTime.from(clock.instant()))
                    }
                } catch (_: NoSuchFileException) {
                    // Hit maintenance is best-effort: pruning can remove the record after it is read.
                }
                report(key, "hit")
                return Verdict.Verified
            }
            if (!valid) {
                // The store is best-effort: damaged records require fresh verification.
                Files.deleteIfExists(entry)
                report(key, "corrupt")
            }
        }
        val start = System.nanoTime()
        val verdict = try {
            verify()
        } finally {
            report(key, "miss", (System.nanoTime() - start) / NANOS_PER_SECOND)
        }
        check(!valid || verdict !is Verdict.Failed) {
            "Verification cache outcome disagreement for $key: stored success, fresh failure\n$program"
        }
        when (verdict) {
            Verdict.Verified -> store(shard, entry, expected, key)
            is Verdict.Failed -> report(key, "unstorable")
            is Verdict.TimedOut -> {}
        }
        return verdict
    }

    private fun store(shard: Path, entry: Path, record: ByteArray, key: String) {
        Files.createDirectories(shard)
        val temporary = Files.createTempFile(shard, ".verification-", ".tmp")
        try {
            Files.write(temporary, record)
            Files.move(temporary, entry, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            report(key, "stored")
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun report(key: String, event: String, seconds: Double = 0.0) {
        reportDirectory?.let {
            Files.createDirectories(it)
            Files.writeString(Files.createTempFile(it, "program-", ".tsv"), "${key.take(REPORT_KEY_LENGTH)}\t$event\t$seconds\n")
        }
    }

    companion object {
        private const val NANOS_PER_SECOND = 1e9
        private const val REPORT_KEY_LENGTH = 16
        private const val SAMPLE_HASH_DIGITS = 8
        private const val HEX_RADIX = 16
        private const val SAMPLE_THRESHOLD = 0x1_0000_0000L / 20

        fun fingerprint(parts: List<String>): String {
            val digest = MessageDigest.getInstance("SHA-256")
            parts.forEach { part ->
                val bytes = part.toByteArray(Charsets.UTF_8)
                digest.update(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(bytes.size).array())
                digest.update(bytes)
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        private data class FileVersion(val path: Path, val size: Long, val modified: FileTime)

        private val currentDigests = ConcurrentHashMap<FileVersion, String>()

        /**
         * The [fileDigest] of [path], computed once for each size and modification time the file has had in this JVM.
         */
        fun currentFileDigest(path: Path): String {
            val attributes = Files.readAttributes(path, BasicFileAttributes::class.java)
            val version = FileVersion(path.toAbsolutePath(), attributes.size(), attributes.lastModifiedTime())
            return currentDigests.computeIfAbsent(version) { fileDigest(path) }
        }

        private val conversionPackages = listOf(
            "cli", "common", "core", "facts", "intrinsics", "locality", "plugin", "readonly", "type", "uniqueness",
        ).map { "org/jetbrains/kotlin/formver/$it/" }

        private val conversionResources = listOf("external-specs/", "META-INF/formver/")

        private fun affectsOutcome(entry: String): Boolean =
            (conversionPackages + conversionResources).none { entry.startsWith(it) } &&
                !(entry.startsWith("META-INF/") && entry.endsWith(".kotlin_module"))

        /**
         * Covers every entry of a jar except those of the conversion modules, whose effect on an outcome is the program
         * text and the options, and Kotlin module metadata. Covers the class files of a directory. Names and contents
         * count; order and timestamps do not.
         */
        fun artifactDigest(path: Path): String {
            if (Files.isRegularFile(path)) return jarDigest(path)
            require(Files.isDirectory(path)) { "Verification module artifact is absent: $path" }
            val parts = Files.walk(path).use { files ->
                files.filter { Files.isRegularFile(it) && it.toString().endsWith(".class") }
                    .sorted().map { listOf(path.relativize(it).toString(), fileDigest(it)) }.toList().flatten()
            }
            require(parts.isNotEmpty()) { "Verification module contains no classes: $path" }
            return fingerprint(parts)
        }

        private fun jarDigest(path: Path): String = JarFile(path.toFile()).use { jar ->
            val entries = jar.entries().asSequence().filter { !it.isDirectory && affectsOutcome(it.name) }.sortedBy { it.name }
            val parts = entries.flatMap { entry -> listOf(entry.name, jar.getInputStream(entry).use(::streamDigest)) }.toList()
            require(parts.isNotEmpty()) { "Verification module contains no entries: $path" }
            fingerprint(parts)
        }

        fun fileDigest(path: Path): String = Files.newInputStream(path).use(::streamDigest)

        private fun streamDigest(input: InputStream): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
