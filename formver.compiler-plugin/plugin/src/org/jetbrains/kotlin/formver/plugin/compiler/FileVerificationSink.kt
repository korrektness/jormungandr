/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.formver.viper.SiliconFrontend
import org.jetbrains.kotlin.formver.viper.errors.VerifierError

/**
 * File-owned batch. Each worker reuses its own backends; replay stays on the checker thread. Each time [programLimit]
 * programs are pending, [submit] verifies them and drops them, so at most that many are held at once.
 */
internal class FileVerificationSink(
    private val workers: Int,
    private val nanoTime: () -> Long = System::nanoTime,
    private val programLimit: Int = DEFAULT_PROGRAM_LIMIT,
    private val backendFactory: (VerificationRequest) -> FileVerificationBackend = ::siliconBackend,
) : VerificationSink {
    private data class Pending(val request: VerificationRequest, val job: Job)

    private data class Job(val replay: (() -> VerificationResult) -> Unit, var result: VerificationResult? = null)

    private val jobs = mutableListOf<Job>()
    private val pending = mutableListOf<Pending>()
    private val failures = mutableListOf<Throwable>()
    private var interruption: InterruptedException? = null
    private var stopped = false

    /** Once a batch stops, later requests are not verified. An interruption of the batch stays flagged on the checker. */
    override fun submit(request: VerificationRequest, replay: (() -> VerificationResult) -> Unit) {
        val job = Job(replay)
        jobs += job
        pending += Pending(request, job)
        if (atProgramLimit()) {
            verifyPending()
            if (interruption != null) Thread.currentThread().interrupt()
        }
    }

    private fun atProgramLimit(): Boolean = pending.size >= programLimit

    /**
     * Replay all available results before propagating failure. In order of precedence: checker
     * interruption captured by the batch runner, terminal job failures, worker lifecycle failures,
     * then replay failures. Interruption during replay counts as a replay failure. If interrupted,
     * the checker restores its interrupt flag after replay.
     */
    fun flush() {
        val replay = ReplayState()
        try {
            verifyPending()
            if (Thread.interrupted() && interruption == null) interruption = InterruptedException("File verification interrupted")
            replayAll(replay)
        } finally {
            finishReplay(replay)
        }
    }

    private fun finishReplay(replay: ReplayState) {
        jobs.clear()
        pending.clear()
        failures.clear()
        interruption = null
        stopped = false
        if (replay.restoreInterrupt) Thread.currentThread().interrupt()
    }

    private fun replayAll(replay: ReplayState) {
        replay.restoreInterrupt = interruption != null
        replay.primary = interruption
        collectFailures(replay)
        replayResults(replay)
        replay.primary?.let { throw it }
        check(allVerified()) { "File verification stopped without a batch failure" }
    }

    private fun collectFailures(replay: ReplayState) {
        for (job in jobs) job.result?.terminalFailure()?.let { replay.collect(it) }
        for (error in failures) replay.collect(error)
    }

    private fun replayResults(replay: ReplayState) {
        for (job in jobs) {
            val result = job.result
            if (result != null) replayOne(job, result, replay)
        }
    }

    private fun allVerified(): Boolean = jobs.none { it.result == null }

    private fun replayOne(job: Job, result: VerificationResult, replay: ReplayState) {
        var replayInterrupted = false
        try {
            job.replay { result }
        } catch (error: Throwable) {
            replayInterrupted = error is InterruptedException && error !== result.failure
            replay.collect(error)
        } finally {
            val flagged = Thread.interrupted()
            if (flagged && !replayInterrupted) replay.collect(InterruptedException("File verification replay interrupted"))
            replay.restoreInterrupt = replay.restoreInterrupt || replayInterrupted || flagged
        }
    }

    private fun verifyPending() {
        val taken = pending.toList()
        pending.clear()
        if (stopped || taken.isEmpty()) return
        val factory = backendFactory
        val clock = nanoTime
        val batch = FileBatchRunner.run(taken.map { it.request }, workers, { WorkerBackends(factory, clock) },
            { it.terminalFailure() }, { backends, request -> backends.verify(request) })
        taken.zip(batch.results) { item, result -> item.job.result = result }
        failures += batch.failures
        interruption = batch.interruption
        stopped = batch.interruption != null || batch.failures.isNotEmpty() ||
            batch.results.any { it?.terminalFailure() != null }
    }

    private companion object {
        const val DEFAULT_PROGRAM_LIMIT = 16
    }
}

private class ReplayState {
    var primary: Throwable? = null
    var restoreInterrupt = false

    fun collect(error: Throwable) {
        val first = primary
        if (first == null) primary = error
        else if (first !== error && first.suppressed.none { it === error }) first.addSuppressed(error)
    }
}

private fun Throwable.isTerminalVerificationFailure() = this is InterruptedException || (this !is Exception && this !is NotImplementedError)

private fun VerificationResult.terminalFailure() = failure?.takeIf { it.isTerminalVerificationFailure() }

internal interface FileVerificationBackend : AutoCloseable {
    fun verify(program: viper.silver.ast.Program, onError: (VerifierError) -> Unit)
}

private fun siliconBackend(request: VerificationRequest): FileVerificationBackend {
    val frontend = SiliconFrontend(request.z3Exe, timeoutSeconds = request.timeoutSeconds,
        cacheDirectory = request.cacheDirectory, pluginOptions = request.pluginOptions, counterexamples = request.counterexamples,
        cacheReportDirectory = request.cacheReportDirectory)
    return object : FileVerificationBackend {
        override fun verify(program: viper.silver.ast.Program, onError: (VerifierError) -> Unit) = frontend.verify(program, onError)
        override fun close() = frontend.close()
    }
}

private class WorkerBackends(
    private val factory: (VerificationRequest) -> FileVerificationBackend,
    private val nanoTime: () -> Long,
) : AutoCloseable {
    private data class Options(
        val z3: String, val timeout: Int, val cache: java.nio.file.Path?,
        val plugins: List<String>, val counterexamples: Boolean, val cacheReport: java.nio.file.Path?,
    )
    private var current: Pair<Options, FileVerificationBackend>? = null

    fun verify(request: VerificationRequest): VerificationResult {
        val key = Options(request.z3Exe, request.timeoutSeconds, request.cacheDirectory, request.pluginOptions,
            request.counterexamples, request.cacheReportDirectory)
        val errors = mutableListOf<VerifierError>()
        val started = nanoTime()
        if (current != null && current?.first != key) close()
        val failure = verifyAttempt(key, request) { errors += it }
        val outcome = if (Thread.currentThread().isInterrupted && failure?.isTerminalVerificationFailure() != true) {
            InterruptedException("File verification worker interrupted").also { if (failure != null) it.addSuppressed(failure) }
        } else failure
        return VerificationResult(errors.toList(), outcome, elapsedNanoseconds(started, nanoTime()))
    }

    private fun verifyAttempt(key: Options, request: VerificationRequest, onError: (VerifierError) -> Unit): Throwable? = try {
        if (current == null) current = key to factory(request)
        checkNotNull(current).second.verify(request.program, onError)
        null
    } catch (error: Throwable) {
        error
    }

    override fun close() {
        val previous = current
        current = null
        previous?.second?.close()
    }
}
