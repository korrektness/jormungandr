/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.cli

import org.jetbrains.kotlin.compiler.plugin.*
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.config.CompilerConfigurationKey
import org.jetbrains.kotlin.formver.common.*
import org.jetbrains.kotlin.util.capitalizeDecapitalize.toUpperCaseAsciiOnly
import java.io.File

object FormalVerificationConfigurationKeys {
    val COUNTEREXAMPLES: CompilerConfigurationKey<Boolean> = CompilerConfigurationKey.create("counterexamples")
    val VERIFICATION_CACHE_DIRECTORY: CompilerConfigurationKey<String> = CompilerConfigurationKey.create("verification cache directory")
    val VERIFICATION_CACHE_REPORT: CompilerConfigurationKey<String> = CompilerConfigurationKey.create("verification cache report")
    val VERIFICATION_TIMEOUT: CompilerConfigurationKey<Int> = CompilerConfigurationKey.create("verification timeout")
    val VERIFICATION_WORKERS: CompilerConfigurationKey<Int> = CompilerConfigurationKey.create("verification workers")
    val LOG_LEVEL: CompilerConfigurationKey<LogLevel> = CompilerConfigurationKey.create("viper log level")
    val ERROR_STYLE: CompilerConfigurationKey<ErrorStyle> = CompilerConfigurationKey.create("error style")
    val CONVERSION_TARGETS_SELECTION: CompilerConfigurationKey<TargetsSelection> =
        CompilerConfigurationKey.create("conversion targets selection")
    val VERIFICATION_TARGETS_SELECTION: CompilerConfigurationKey<TargetsSelection> =
        CompilerConfigurationKey.create("verification targets selection")
    val DUMP_UNIQUENESS_CFG: CompilerConfigurationKey<Boolean> =
        CompilerConfigurationKey.create("dump uniqueness CFG")
    val EXTERNAL_SPEC_FILES: CompilerConfigurationKey<List<File>> =
        CompilerConfigurationKey.create("external specification sources")
    val TRUST_REPORT: CompilerConfigurationKey<File> = CompilerConfigurationKey.create("trust report")
    val INPUTS_ONLY: CompilerConfigurationKey<Boolean> = CompilerConfigurationKey.create("record inputs without verification")
    val INPUT_MANIFEST: CompilerConfigurationKey<File> = CompilerConfigurationKey.create("compiler input manifest")
    val DECLARATION_REPORT: CompilerConfigurationKey<File> = CompilerConfigurationKey.create("declaration report")
    val PROOF_CHECKOUT: CompilerConfigurationKey<File> = CompilerConfigurationKey.create("proof checkout")
    val PROOF_COMPILATION: CompilerConfigurationKey<String> = CompilerConfigurationKey.create("proof compilation")
    val OVERFLOW_CHECKS: CompilerConfigurationKey<OverflowChecks> = CompilerConfigurationKey.create("overflow checks")
    val VERIFY_ONLY: CompilerConfigurationKey<List<String>> = CompilerConfigurationKey.create("files to verify")
    val EXCEPTION_FREE_BY_DEFAULT: CompilerConfigurationKey<Boolean> = CompilerConfigurationKey.create("exception free by default")
}

/**
 * An option of the plugin. [store] parses a value of the option and puts it in a configuration; it throws
 * [IllegalArgumentException] for a value that the option does not accept.
 */
class FormalVerificationOption internal constructor(
    override val optionName: String,
    override val valueDescription: String,
    override val description: String,
    override val allowMultipleOccurrences: Boolean,
    internal val store: CompilerConfiguration.(String) -> Unit,
) : AbstractCliOption {
    override val required: Boolean get() = false
}

@OptIn(ExperimentalCompilerApi::class)
class FormalVerificationCommandLineProcessor : CommandLineProcessor {
    companion object {
        private val options = mutableListOf<FormalVerificationOption>()

        private fun <T : Any> option(
            name: String, valueDescription: String, description: String, key: CompilerConfigurationKey<T>, parse: (String) -> T,
        ) = FormalVerificationOption(name, valueDescription, description, allowMultipleOccurrences = false) { put(key, parse(it)) }
            .also { options += it }

        private fun <T : Any> repeatableOption(
            name: String, valueDescription: String, description: String, key: CompilerConfigurationKey<List<T>>, parse: (String) -> T,
        ) = FormalVerificationOption(name, valueDescription, description, allowMultipleOccurrences = true) { add(key, parse(it)) }
            .also { options += it }

        private fun nonBlank(value: String): String = value.also { require(it.isNotBlank()) }

        private fun nonBlankFile(value: String): File = File(nonBlank(value))

        private fun nonNegativeInt(value: String): Int = value.toInt().also { require(it >= 0) }

        private inline fun <reified E : Enum<E>> enumValue(value: String): E = enumValueOf(value.toUpperCaseAsciiOnly())

        val COUNTEREXAMPLES_OPTION = option(
            FormalVerificationPluginNames.COUNTEREXAMPLES_OPTION_NAME, "<true|false>", "Generate mapped counterexamples",
            FormalVerificationConfigurationKeys.COUNTEREXAMPLES, String::toBooleanStrict,
        )
        val VERIFICATION_CACHE_DIRECTORY_OPTION = option(
            FormalVerificationPluginNames.VERIFICATION_CACHE_DIRECTORY_OPTION_NAME, "<directory>",
            "Directory for successful verification results",
            FormalVerificationConfigurationKeys.VERIFICATION_CACHE_DIRECTORY, ::nonBlank,
        )
        val VERIFICATION_CACHE_REPORT_OPTION = option(
            FormalVerificationPluginNames.VERIFICATION_CACHE_REPORT_OPTION_NAME, "<directory>",
            "Directory for one cache event record per verified program",
            FormalVerificationConfigurationKeys.VERIFICATION_CACHE_REPORT, ::nonBlank,
        )
        val VERIFICATION_TIMEOUT_OPTION = option(
            FormalVerificationPluginNames.VERIFICATION_TIMEOUT_OPTION_NAME, "<seconds>",
            "Time limit for verifying each declaration; 0 disables it",
            FormalVerificationConfigurationKeys.VERIFICATION_TIMEOUT, ::nonNegativeInt,
        )
        val VERIFICATION_WORKERS_OPTION = option(
            FormalVerificationPluginNames.VERIFICATION_WORKERS_OPTION_NAME, "<count>", "Number of full-file verification workers",
            FormalVerificationConfigurationKeys.VERIFICATION_WORKERS, ::nonNegativeInt,
        )
        val LOG_LEVEL_OPTION = option(
            FormalVerificationPluginNames.LOG_LEVEL_OPTION_NAME, "<log_level>", "Viper log level",
            FormalVerificationConfigurationKeys.LOG_LEVEL,
        ) { enumValue<LogLevel>(it) }
        val ERROR_STYLE_OPTION = option(
            FormalVerificationPluginNames.ERROR_STYLE_NAME, "<error_style>", "Style of error messages",
            FormalVerificationConfigurationKeys.ERROR_STYLE,
        ) { enumValue<ErrorStyle>(it) }
        val CONVERSION_TARGETS_SELECTION_OPTION = option(
            FormalVerificationPluginNames.CONVERSION_TARGETS_SELECTION_OPTION_NAME, "<conversion_targets_selection>",
            "Choice of targets to convert to Viper",
            FormalVerificationConfigurationKeys.CONVERSION_TARGETS_SELECTION,
        ) { enumValue<TargetsSelection>(it) }
        val VERIFICATION_TARGETS_SELECTION_OPTION = option(
            FormalVerificationPluginNames.VERIFICATION_TARGETS_SELECTION_OPTION_NAME, "<verification_targets_selection>",
            "Choice of targets to verify",
            FormalVerificationConfigurationKeys.VERIFICATION_TARGETS_SELECTION,
        ) { enumValue<TargetsSelection>(it) }
        val DUMP_UNIQUENESS_CFG_OPTION = option(
            FormalVerificationPluginNames.DUMP_UNIQUENESS_CFG_OPTION_NAME, "<true|false>",
            "Dump the uniqueness CFG augmented with flow information",
            FormalVerificationConfigurationKeys.DUMP_UNIQUENESS_CFG, String::toBooleanStrict,
        )
        val EXTERNAL_SPEC_OPTION = repeatableOption(
            FormalVerificationPluginNames.EXTERNAL_SPEC_OPTION_NAME, "<path>",
            "Kotlin source file specifying external code; analysed but not compiled",
            FormalVerificationConfigurationKeys.EXTERNAL_SPEC_FILES,
        ) { value -> File(value).also { require(it.isFile && it.extension == "kt") { "$value is not a Kotlin source file." } } }
        val TRUST_REPORT_OPTION = option(
            FormalVerificationPluginNames.TRUST_REPORT_OPTION_NAME, "<path>",
            "File listing each verified declaration with the trusted assumptions it relies on",
            FormalVerificationConfigurationKeys.TRUST_REPORT, ::nonBlankFile,
        )
        val DECLARATION_REPORT_OPTION = option(
            FormalVerificationPluginNames.DECLARATION_REPORT_OPTION_NAME, "<path>",
            "Tab-separated file with the conversion and verification outcome of each function",
            FormalVerificationConfigurationKeys.DECLARATION_REPORT, ::nonBlankFile,
        )

        init {
            option(
                "proof_checkout", "<path>", "Logical checkout root for proof program identities",
                FormalVerificationConfigurationKeys.PROOF_CHECKOUT, ::nonBlankFile,
            )
            option(
                "proof_compilation", "<id>", "Census compilation ID for proof program identities",
                FormalVerificationConfigurationKeys.PROOF_COMPILATION, ::nonBlank,
            )
            option(
                "input_manifest", "<path>", "Record inputs presented to FIR checkers",
                FormalVerificationConfigurationKeys.INPUT_MANIFEST, ::nonBlankFile,
            )
            option(
                "inputs_only", "<true|false>", "Record inputs without enabling Formver analysis",
                FormalVerificationConfigurationKeys.INPUTS_ONLY, String::toBooleanStrict,
            )
        }

        val OVERFLOW_CHECKS_OPTION = option(
            FormalVerificationPluginNames.OVERFLOW_CHECKS_OPTION_NAME, "<bounded|all>",
            "Choice of executable integer operations checked for overflow",
            FormalVerificationConfigurationKeys.OVERFLOW_CHECKS,
        ) { enumValue<OverflowChecks>(it) }
        val VERIFY_ONLY_OPTION = repeatableOption(
            FormalVerificationPluginNames.VERIFY_ONLY_OPTION_NAME, "<glob>",
            "Source files to verify, as a glob pattern over whole paths; every file when the option is absent",
            FormalVerificationConfigurationKeys.VERIFY_ONLY,
        ) { it.also(SelectedFiles::requireValidPattern) }
        val EXCEPTION_FREE_BY_DEFAULT_OPTION = option(
            FormalVerificationPluginNames.EXCEPTION_FREE_BY_DEFAULT_OPTION_NAME, "<true|false>",
            "Check that every source function without a throwsOnlyIf block throws no exception",
            FormalVerificationConfigurationKeys.EXCEPTION_FREE_BY_DEFAULT, String::toBooleanStrict,
        )
    }

    override val pluginId: String = FormalVerificationPluginNames.PLUGIN_ID
    override val pluginOptions: Collection<AbstractCliOption> get() = options

    override fun processOption(option: AbstractCliOption, value: String, configuration: CompilerConfiguration) {
        if (option !is FormalVerificationOption) throw CliOptionProcessingException("Unknown option: ${option.optionName}")
        try {
            option.store(configuration, value)
        } catch (e: IllegalArgumentException) {
            throw CliOptionProcessingException(
                "Value $value is not a valid argument for option ${option.optionName}.",
                e
            )
        }
    }
}
