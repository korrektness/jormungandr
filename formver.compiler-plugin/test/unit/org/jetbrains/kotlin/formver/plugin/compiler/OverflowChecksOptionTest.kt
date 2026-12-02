package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.compiler.plugin.AbstractCliOption
import org.jetbrains.kotlin.compiler.plugin.CliOptionProcessingException
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.formver.cli.FormalVerificationCommandLineProcessor
import org.jetbrains.kotlin.formver.cli.FormalVerificationConfigurationKeys
import org.jetbrains.kotlin.formver.common.OverflowChecks
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@OptIn(ExperimentalCompilerApi::class, CompilerConfiguration.Internals::class)
class OverflowChecksOptionTest {
    private val option: AbstractCliOption = FormalVerificationCommandLineProcessor.OVERFLOW_CHECKS_OPTION

    @Test
    fun `overflow checks option forwards its modes and rejects others`() {
        val processor = FormalVerificationCommandLineProcessor()
        assertTrue(option in processor.pluginOptions)
        for ((value, checks) in listOf("bounded" to OverflowChecks.BOUNDED, "all" to OverflowChecks.ALL)) {
            val configuration = CompilerConfiguration()
            processor.processOption(option, value, configuration)
            assertEquals(checks, configuration.get(FormalVerificationConfigurationKeys.OVERFLOW_CHECKS))
        }
        assertFailsWith<CliOptionProcessingException> { processor.processOption(option, "some", CompilerConfiguration()) }
    }
}
