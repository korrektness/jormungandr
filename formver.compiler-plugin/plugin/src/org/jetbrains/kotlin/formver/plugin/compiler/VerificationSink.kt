/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.formver.common.PluginConfiguration
import org.jetbrains.kotlin.formver.viper.SiliconFrontend
import org.jetbrains.kotlin.formver.viper.Verdict
import org.jetbrains.kotlin.formver.viper.errors.VerifierError
import java.nio.file.Path

/** The options that a Silicon backend is built with. Requests with equal options can share one backend. */
internal data class BackendOptions(
    val z3Exe: String,
    val timeoutSeconds: Int,
    val cacheDirectory: Path?,
    val pluginOptions: List<String>,
    val counterexamples: Boolean,
    val cacheReportDirectory: Path? = null,
) {
    /** A new backend with these options, which the caller closes. */
    fun frontend(): SiliconFrontend = SiliconFrontend(
        z3Exe, timeoutSeconds = timeoutSeconds, cacheDirectory = cacheDirectory, pluginOptions = pluginOptions,
        counterexamples = counterexamples, cacheReportDirectory = cacheReportDirectory,
    )
}

/** A complete independent program and the options of the backend that verifies it. */
internal data class VerificationRequest(val program: viper.silver.ast.Program, val backend: BackendOptions)

internal fun PluginConfiguration.verificationRequest(
    program: viper.silver.ast.Program, z3Exe: String, counterexamples: Boolean = this.counterexamples,
) = VerificationRequest(
    program,
    BackendOptions(
        z3Exe, verificationTimeoutSeconds, verificationCacheDirectory?.let { Path.of(it) },
        verificationCacheOptions.toList(), counterexamples, verificationCacheReportDirectory?.let { Path.of(it) },
    ),
)

/** The outcome of one request: the [verdict] the backend reached, the [failure] that ended the attempt, or both. */
internal data class VerificationResult(val verdict: Verdict?, val failure: Throwable? = null, val elapsedNanos: Long? = null) {
    val errors: List<VerifierError> get() = (verdict as? Verdict.Failed)?.errors.orEmpty()

    /** The verdict of an attempt that did not fail. */
    fun verdictOrThrow(): Verdict {
        failure?.let { throw it }
        return checkNotNull(verdict) { "A verification attempt has neither a verdict nor a failure." }
    }
}

/**
 * Replay each available result exactly once, in submission order, on the checker thread while its
 * captured contexts remain valid. A stopped batch may leave unstarted requests without a result.
 * Workers receive only requests and return results, never replay
 * closures. At replay, the supplied function returns the result; a deferred sink supplies the
 * backend elapsed time in [VerificationResult.elapsedNanos]. The immediate sink executes the
 * backend in that function, inside the checker's progress scope.
 */
internal fun interface VerificationSink {
    fun submit(request: VerificationRequest, replay: (() -> VerificationResult) -> Unit)
}

internal object ImmediateVerificationSink : VerificationSink {
    override fun submit(request: VerificationRequest, replay: (() -> VerificationResult) -> Unit) {
        replay {
            var verdict: Verdict? = null
            val failure = verifyAttempt(request) { verdict = it }
            VerificationResult(verdict, failure)
        }
    }

    private fun verifyAttempt(request: VerificationRequest, onVerdict: (Verdict) -> Unit): Exception? = try {
        request.backend.frontend().use { onVerdict(it.verify(request.program)) }
        null
    } catch (error: Exception) {
        error
    }
}
