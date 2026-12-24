package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.compiler.plugin.AbstractCliOption
import org.jetbrains.kotlin.compiler.plugin.CliOptionProcessingException
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.formver.cli.FormalVerificationCommandLineProcessor
import org.jetbrains.kotlin.formver.cli.FormalVerificationConfigurationKeys
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@OptIn(ExperimentalCompilerApi::class, CompilerConfiguration.Internals::class)
class VerifyOnlyOptionTest {
    private val option: AbstractCliOption = FormalVerificationCommandLineProcessor.VERIFY_ONLY_OPTION

    @Test
    fun `patterns accumulate and a malformed one is rejected`() {
        val processor = FormalVerificationCommandLineProcessor()
        assertTrue(option in processor.pluginOptions)
        val configuration = CompilerConfiguration()
        val patterns = listOf("**/ledger/*.kt", "**/Rate.kt")
        patterns.forEach { processor.processOption(option, it, configuration) }
        assertEquals(patterns, configuration.getList(FormalVerificationConfigurationKeys.VERIFY_ONLY))
        for (malformed in listOf("", "**/[")) {
            assertFailsWith<CliOptionProcessingException> { processor.processOption(option, malformed, CompilerConfiguration()) }
        }
    }
}
