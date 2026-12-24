/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.gradle

import org.jetbrains.kotlin.formver.common.FormalVerificationPluginNames
import org.jetbrains.kotlin.gradle.plugin.SubpluginOption


open class FormVerExtension {
    internal var myCounterexamples: Boolean? = null

    open fun counterexamples(enabled: Boolean) {
        myCounterexamples = enabled
    }

    internal var myExceptionFreeByDefault: Boolean? = null

    /** Checks that every source function without a `throwsOnlyIf` block throws no exception; see docs/configuration.md. */
    open fun exceptionFreeByDefault(enabled: Boolean) {
        myExceptionFreeByDefault = enabled
    }

    internal var myOverflowChecks: String? = null

    /** Selects the executable integer operations checked for overflow, `bounded` or `all`; see docs/configuration.md. */
    open fun overflowChecks(checks: String) {
        myOverflowChecks = checks
    }

    internal var myVerificationCacheDirectory: String? = null

    open fun verificationCacheDirectory(directory: String) {
        require(directory.isNotBlank())
        myVerificationCacheDirectory = directory
    }

    internal var myVerificationTimeout: Int? = null

    /** Limits the verification of each declaration to [seconds]; 0 disables the limit. */
    open fun verificationTimeout(seconds: Int) {
        require(seconds >= 0)
        myVerificationTimeout = seconds
    }

    internal var myVerificationWorkers: Int = 2

    /** Selects the verification worker count; see docs/configuration.md. */
    open fun verificationWorkers(workers: Int) {
        require(workers >= 0)
        myVerificationWorkers = workers
    }

    internal fun verificationWorkersOption(): SubpluginOption =
        SubpluginOption(FormalVerificationPluginNames.VERIFICATION_WORKERS_OPTION_NAME, myVerificationWorkers.toString())

    internal var myLogLevel: String? = null
    internal var myErrorStyle: String? = null
    internal var myConversionTargetsSelection: String? = null
    internal var myVerificationTargetsSelection: String? = null
    internal var myDumpUniquenessCFG: Boolean? = null
    internal val myExternalSpecs = mutableListOf<Any>()

    open fun logLevel(logLevel: String) {
        myLogLevel = logLevel
    }

    open fun errorStyle(style: String) {
        myErrorStyle = style
    }

    open fun conversionTargetsSelection(selection: String) {
        myConversionTargetsSelection = selection
    }

    open fun verificationTargetsSelection(selection: String) {
        myVerificationTargetsSelection = selection
    }

    open fun dumpUniquenessCFG(enabled: Boolean) {
        myDumpUniquenessCFG = enabled
    }

    internal val myVerifyOnly = mutableListOf<String>()

    /** Verifies only the source files that match one of the glob [patterns] over whole paths; see docs/configuration.md. */
    open fun verifyOnly(vararg patterns: String) {
        myVerifyOnly.addAll(patterns)
    }

    /**
     * Adds Kotlin source files that specify code outside the module. The compiler analyses them but does not compile
     * them. Paths resolve as in `Project.files`.
     */
    open fun externalSpec(vararg paths: Any) {
        myExternalSpecs.addAll(paths)
    }
}
