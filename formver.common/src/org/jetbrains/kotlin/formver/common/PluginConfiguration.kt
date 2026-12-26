/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.common

import org.jetbrains.kotlin.cli.common.messages.MessageCollector

data class PluginConfiguration(
    val logLevel: LogLevel,
    val errorStyle: ErrorStyle,
    val conversionSelection: TargetsSelection,
    val verificationSelection: TargetsSelection,
    val dumpUniquenessCFG: Boolean,
    /** Receives the stack traces of internal errors, which diagnostics do not carry. */
    val messageCollector: MessageCollector,
    val verificationCacheDirectory: String? = null,
    val verificationCacheReportDirectory: String? = null,
    val externalSpecs: ExternalSpecSources = ExternalSpecSources.NONE,
    val counterexamples: Boolean = false,
    /** Bounds the verification of each Viper program, in seconds; zero leaves it unbounded. */
    val verificationTimeoutSeconds: Int = DEFAULT_VERIFICATION_TIMEOUT_SECONDS,
    /** Collects each verified program's trusted assumptions for the trust report; null when none is written. */
    val trustLedger: TrustLedger? = null,
    /** Collects the declarations whose programs verified, for [VerifiedMarker]; null when nothing marks them. */
    val verifiedDeclarations: VerifiedDeclarations? = null,
    /** File-batch worker selection; see docs/configuration.md. */
    val verificationWorkers: Int = 0,
    val declarationReport: DeclarationReport? = null,
    /** Gives every source function without a `throwsOnlyIf` block the condition `false`; see SPECIFICATIONS.md, "Exception freedom". */
    val exceptionFreeByDefault: Boolean = false,
    val overflowChecks: OverflowChecks = OverflowChecks.defaultBehaviour(),
    /** The files whose declarations are converted and verified. */
    val selectedFiles: SelectedFiles = SelectedFiles.ALL,
) {
    companion object {
        const val DEFAULT_VERIFICATION_TIMEOUT_SECONDS = 300
    }

    /** Includes selection and diagnostic settings conservatively in the verification identity. */
    val verificationCacheOptions: List<String>
        get() = listOf(logLevel.name, errorStyle.name, conversionSelection.name, verificationSelection.name, dumpUniquenessCFG.toString())

    /** Whether the checkers convert declarations to Viper. */
    val converts: Boolean get() = conversionSelection == TargetsSelection.ALL_TARGETS

    /** Whether the checkers verify the programs they convert. Implies [converts]. */
    val verifies: Boolean get() = verificationSelection == TargetsSelection.ALL_TARGETS

    /** Whether the declarations of the file at [path] are converted and verified. */
    fun selects(path: String?): Boolean = path == null || path in selectedFiles

    init {
        require(verificationWorkers >= 0) { "Invalid verification worker count: $verificationWorkers" }
        require(verificationTimeoutSeconds >= 0) { "The verification timeout may not be negative." }
        require(conversionSelection >= verificationSelection) {
            "Conversion options may not be stricter than verification options; converting $conversionSelection but verifying $verificationSelection."
        }
    }
}
