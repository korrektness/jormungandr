package org.jetbrains.kotlin.formver.plugin.services

import org.jetbrains.kotlin.formver.viper.Verdict
import org.jetbrains.kotlin.formver.viper.VerificationResultCache
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/**
 * Skips a conversion test that has passed with the same inputs: the contents of [classpath], the files under
 * [sharedInputs], the test data file with its goldens, and the JVM. [results] stores the passes.
 */
class ConversionResultCache(
    private val results: VerificationResultCache,
    private val classpath: List<Path>,
    private val sharedInputs: List<Path>,
) {
    /** Runs [test] for [testDataFile] unless its pass is stored, and stores a pass. A failure propagates. */
    fun run(testDataFile: Path, test: () -> Unit) {
        val stem = testDataFile.fileName.toString().substringBeforeLast('.')
        val own = Files.list(testDataFile.parent).use { files ->
            files.filter { it.fileName.toString().startsWith("$stem.") }.toList()
        }
        val inputs = (own + sharedInputs.flatMap(::filesUnder)).sorted()
        val description = inputs.joinToString("\n", prefix = "formver-conversion-v1\n$testDataFile\n") {
            "$it ${VerificationResultCache.currentFileDigest(it)}"
        }
        val code = VerificationResultCache.fingerprint(classpath.map { entry ->
            VerificationResultCache.fingerprint(filesUnder(entry).flatMap {
                listOf(entry.relativize(it).toString(), VerificationResultCache.currentFileDigest(it))
            })
        })
        val jvm = listOf("java.runtime.version", "java.vendor", "os.name", "os.arch").map(System::getProperty)
        results.verify(description, code, jvm) {
            test()
            Verdict.Verified
        }
    }

    private fun filesUnder(root: Path): List<Path> {
        if (!Files.exists(root)) return emptyList()
        return Files.walk(root).use { files -> files.filter { Files.isRegularFile(it) }.sorted().toList() }
    }

    companion object {
        /** The cache that the current run's system properties select, or null when they select none. */
        fun forRequest(): ConversionResultCache? {
            val directory = System.getProperty("formver.verificationCacheDirectory") ?: return null
            val classpath = checkNotNull(System.getProperty("formver.conversionClasspath")) {
                "formver.conversionClasspath is not set"
            }
            return ConversionResultCache(
                VerificationResultCache(
                    Path.of(directory),
                    System.getProperty("formver.verificationCacheReport")?.let { Path.of(it, "conversion") },
                    refresh = java.lang.Boolean.getBoolean("formver.verificationCacheRefresh"),
                    coldSample = System.getProperty("formver.verificationColdSample"),
                ),
                classpath.split(File.pathSeparator).map(Path::of),
                listOf("testData/support", "plugin/resources").map { Path.of("formver.compiler-plugin", it) },
            )
        }
    }
}
