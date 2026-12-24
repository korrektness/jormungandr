/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.cli

import org.jetbrains.kotlin.compiler.plugin.*
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.config.CompilerConfigurationKey
import org.jetbrains.kotlin.formver.cli.FormalVerificationConfigurationKeys.CONVERSION_TARGETS_SELECTION
import org.jetbrains.kotlin.formver.cli.FormalVerificationConfigurationKeys.DUMP_UNIQUENESS_CFG
import org.jetbrains.kotlin.formver.cli.FormalVerificationConfigurationKeys.ERROR_STYLE
import org.jetbrains.kotlin.formver.cli.FormalVerificationConfigurationKeys.EXTERNAL_SPEC_FILES
import org.jetbrains.kotlin.formver.cli.FormalVerificationConfigurationKeys.LOG_LEVEL
import org.jetbrains.kotlin.formver.cli.FormalVerificationConfigurationKeys.VERIFICATION_TARGETS_SELECTION
import org.jetbrains.kotlin.formver.common.*
import org.jetbrains.kotlin.formver.common.FormalVerificationPluginNames.CONVERSION_TARGETS_SELECTION_OPTION_NAME
import org.jetbrains.kotlin.formver.common.FormalVerificationPluginNames.DUMP_UNIQUENESS_CFG_OPTION_NAME
import org.jetbrains.kotlin.formver.common.FormalVerificationPluginNames.ERROR_STYLE_NAME
import org.jetbrains.kotlin.formver.common.FormalVerificationPluginNames.EXTERNAL_SPEC_OPTION_NAME
import org.jetbrains.kotlin.formver.common.FormalVerificationPluginNames.LOG_LEVEL_OPTION_NAME
import org.jetbrains.kotlin.formver.common.FormalVerificationPluginNames.VERIFICATION_TARGETS_SELECTION_OPTION_NAME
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

@OptIn(ExperimentalCompilerApi::class)
class FormalVerificationCommandLineProcessor : CommandLineProcessor {
    companion object {
        val COUNTEREXAMPLES_OPTION = CliOption(
            FormalVerificationPluginNames.COUNTEREXAMPLES_OPTION_NAME, "<true|false>",
            "Generate mapped counterexamples", required = false, allowMultipleOccurrences = false,
        )
        val VERIFICATION_CACHE_DIRECTORY_OPTION = CliOption(
            FormalVerificationPluginNames.VERIFICATION_CACHE_DIRECTORY_OPTION_NAME, "<directory>",
            "Directory for successful verification results", required = false, allowMultipleOccurrences = false
        )
        val VERIFICATION_CACHE_REPORT_OPTION = CliOption(
            FormalVerificationPluginNames.VERIFICATION_CACHE_REPORT_OPTION_NAME, "<directory>",
            "Directory for one cache event record per verified program", required = false, allowMultipleOccurrences = false
        )
        val VERIFICATION_TIMEOUT_OPTION = CliOption(
            FormalVerificationPluginNames.VERIFICATION_TIMEOUT_OPTION_NAME, "<seconds>",
            "Time limit for verifying each declaration; 0 disables it", required = false, allowMultipleOccurrences = false
        )
        val VERIFICATION_WORKERS_OPTION = CliOption(
            FormalVerificationPluginNames.VERIFICATION_WORKERS_OPTION_NAME, "<count>",
            "Number of full-file verification workers", required = false, allowMultipleOccurrences = false
        )
        val LOG_LEVEL_OPTION = CliOption(
            LOG_LEVEL_OPTION_NAME, "<log_level>", "Viper log level",
            required = false, allowMultipleOccurrences = false
        )
        val ERROR_STYLE_OPTION = CliOption(
            ERROR_STYLE_NAME, "<error_style>", "Style of error messages",
            required = false, allowMultipleOccurrences = false
        )
        val CONVERSION_TARGETS_SELECTION_OPTION = CliOption(
            CONVERSION_TARGETS_SELECTION_OPTION_NAME,
            "<conversion_targets_selection>",
            "Choice of targets to convert to Viper",
            required = false,
            allowMultipleOccurrences = false
        )
        val VERIFICATION_TARGETS_SELECTION_OPTION = CliOption(
            VERIFICATION_TARGETS_SELECTION_OPTION_NAME,
            "<verification_targets_selection>",
            "Choice of targets to verify",
            required = false,
            allowMultipleOccurrences = false
        )
        val DUMP_UNIQUENESS_CFG_OPTION = CliOption(
            DUMP_UNIQUENESS_CFG_OPTION_NAME,
            "<true|false>",
            "Dump the uniqueness CFG augmented with flow information",
            required = false,
            allowMultipleOccurrences = false
        )
        val EXTERNAL_SPEC_OPTION = CliOption(
            EXTERNAL_SPEC_OPTION_NAME,
            "<path>",
            "Kotlin source file specifying external code; analysed but not compiled",
            required = false,
            allowMultipleOccurrences = true
        )
        val TRUST_REPORT_OPTION = CliOption(
            FormalVerificationPluginNames.TRUST_REPORT_OPTION_NAME,
            "<path>",
            "File listing each verified declaration with the trusted assumptions it relies on",
            required = false,
            allowMultipleOccurrences = false
        )
        private val INPUTS_ONLY_OPTION = CliOption(
            "inputs_only", "<true|false>", "Record inputs without enabling Formver analysis",
            required = false, allowMultipleOccurrences = false,
        )
        private val INPUT_MANIFEST_OPTION = CliOption(
            "input_manifest", "<path>", "Record inputs presented to FIR checkers",
            required = false, allowMultipleOccurrences = false,
        )
        val DECLARATION_REPORT_OPTION = CliOption(
            FormalVerificationPluginNames.DECLARATION_REPORT_OPTION_NAME,
            "<path>",
            "Tab-separated file with the conversion and verification outcome of each function",
            required = false,
            allowMultipleOccurrences = false
        )
        private val PROOF_CHECKOUT_OPTION = CliOption(
            "proof_checkout", "<path>", "Logical checkout root for proof program identities",
            required = false, allowMultipleOccurrences = false,
        )
        private val PROOF_COMPILATION_OPTION = CliOption(
            "proof_compilation", "<id>", "Census compilation ID for proof program identities",
            required = false, allowMultipleOccurrences = false,
        )
        val OVERFLOW_CHECKS_OPTION = CliOption(
            FormalVerificationPluginNames.OVERFLOW_CHECKS_OPTION_NAME,
            "<bounded|all>",
            "Choice of executable integer operations checked for overflow",
            required = false,
            allowMultipleOccurrences = false
        )
        val VERIFY_ONLY_OPTION = CliOption(
            FormalVerificationPluginNames.VERIFY_ONLY_OPTION_NAME,
            "<glob>",
            "Source files to verify, as a glob pattern over whole paths; every file when the option is absent",
            required = false,
            allowMultipleOccurrences = true
        )
        val EXCEPTION_FREE_BY_DEFAULT_OPTION = CliOption(
            FormalVerificationPluginNames.EXCEPTION_FREE_BY_DEFAULT_OPTION_NAME,
            "<true|false>",
            "Check that every source function without a throwsOnlyIf block throws no exception",
            required = false,
            allowMultipleOccurrences = false
        )
    }

    override val pluginId: String = FormalVerificationPluginNames.PLUGIN_ID
    override val pluginOptions: Collection<AbstractCliOption> = listOf(
        COUNTEREXAMPLES_OPTION,
        VERIFICATION_CACHE_DIRECTORY_OPTION,
        VERIFICATION_CACHE_REPORT_OPTION,
        VERIFICATION_TIMEOUT_OPTION,
        VERIFICATION_WORKERS_OPTION,
        LOG_LEVEL_OPTION,
        ERROR_STYLE_OPTION,
        CONVERSION_TARGETS_SELECTION_OPTION,
        VERIFICATION_TARGETS_SELECTION_OPTION,
        DUMP_UNIQUENESS_CFG_OPTION,
        EXTERNAL_SPEC_OPTION,
        TRUST_REPORT_OPTION,
        DECLARATION_REPORT_OPTION,
        PROOF_CHECKOUT_OPTION,
        PROOF_COMPILATION_OPTION,
        INPUT_MANIFEST_OPTION,
        INPUTS_ONLY_OPTION,
        OVERFLOW_CHECKS_OPTION,
        VERIFY_ONLY_OPTION,
        EXCEPTION_FREE_BY_DEFAULT_OPTION,
    )

    override fun processOption(option: AbstractCliOption, value: String, configuration: CompilerConfiguration) =
        try {
            when (option) {
                COUNTEREXAMPLES_OPTION -> configuration.put(FormalVerificationConfigurationKeys.COUNTEREXAMPLES, value.toBooleanStrict())
                VERIFICATION_CACHE_DIRECTORY_OPTION -> {
                    require(value.isNotBlank())
                    configuration.put(FormalVerificationConfigurationKeys.VERIFICATION_CACHE_DIRECTORY, value)
                }
                VERIFICATION_CACHE_REPORT_OPTION -> {
                    require(value.isNotBlank())
                    configuration.put(FormalVerificationConfigurationKeys.VERIFICATION_CACHE_REPORT, value)
                }
                VERIFICATION_TIMEOUT_OPTION -> {
                    val seconds = value.toInt()
                    require(seconds >= 0)
                    configuration.put(FormalVerificationConfigurationKeys.VERIFICATION_TIMEOUT, seconds)
                }
                VERIFICATION_WORKERS_OPTION -> {
                    val workers = value.toInt()
                    require(workers >= 0)
                    configuration.put(FormalVerificationConfigurationKeys.VERIFICATION_WORKERS, workers)
                }
                LOG_LEVEL_OPTION -> configuration.put(LOG_LEVEL, LogLevel.valueOf(value.toUpperCaseAsciiOnly()))
                ERROR_STYLE_OPTION ->
                    configuration.put(ERROR_STYLE, ErrorStyle.valueOf(value.toUpperCaseAsciiOnly()))

                CONVERSION_TARGETS_SELECTION_OPTION ->
                    configuration.put(
                        CONVERSION_TARGETS_SELECTION,
                        TargetsSelection.valueOf(value.toUpperCaseAsciiOnly())
                    )

                VERIFICATION_TARGETS_SELECTION_OPTION ->
                    configuration.put(
                        VERIFICATION_TARGETS_SELECTION,
                        TargetsSelection.valueOf(value.toUpperCaseAsciiOnly())
                    )

                DUMP_UNIQUENESS_CFG_OPTION ->
                    configuration.put(DUMP_UNIQUENESS_CFG, value.toBooleanStrict())

                EXTERNAL_SPEC_OPTION -> {
                    val file = File(value)
                    require(file.isFile && file.extension == "kt") { "$value is not a Kotlin source file." }
                    configuration.add(EXTERNAL_SPEC_FILES, file)
                }

                TRUST_REPORT_OPTION -> {
                    require(value.isNotBlank())
                    configuration.put(FormalVerificationConfigurationKeys.TRUST_REPORT, File(value))
                }

                INPUTS_ONLY_OPTION -> configuration.put(FormalVerificationConfigurationKeys.INPUTS_ONLY, value.toBooleanStrict())

                INPUT_MANIFEST_OPTION -> {
                    require(value.isNotBlank())
                    configuration.put(FormalVerificationConfigurationKeys.INPUT_MANIFEST, File(value))
                }

                DECLARATION_REPORT_OPTION -> {
                    require(value.isNotBlank())
                    configuration.put(FormalVerificationConfigurationKeys.DECLARATION_REPORT, File(value))
                }

                PROOF_CHECKOUT_OPTION -> {
                    require(value.isNotBlank())
                    configuration.put(FormalVerificationConfigurationKeys.PROOF_CHECKOUT, File(value))
                }

                PROOF_COMPILATION_OPTION -> {
                    require(value.isNotBlank())
                    configuration.put(FormalVerificationConfigurationKeys.PROOF_COMPILATION, value)
                }

                VERIFY_ONLY_OPTION ->
                    configuration.add(FormalVerificationConfigurationKeys.VERIFY_ONLY, value.also { SelectedFiles.requireValidPattern(it) })

                OVERFLOW_CHECKS_OPTION ->
                    configuration.put(
                        FormalVerificationConfigurationKeys.OVERFLOW_CHECKS,
                        OverflowChecks.valueOf(value.toUpperCaseAsciiOnly())
                    )

                EXCEPTION_FREE_BY_DEFAULT_OPTION ->
                    configuration.put(FormalVerificationConfigurationKeys.EXCEPTION_FREE_BY_DEFAULT, value.toBooleanStrict())

                else -> throw CliOptionProcessingException("Unknown option: ${option.optionName}")
            }
        } catch (e: IllegalArgumentException) {
            throw CliOptionProcessingException(
                "Value $value is not a valid argument for option ${option.optionName}.",
                e
            )
        }
}
