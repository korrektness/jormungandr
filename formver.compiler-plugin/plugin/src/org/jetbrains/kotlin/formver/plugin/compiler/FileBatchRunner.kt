/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.plugin.compiler

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReferenceArray

/** File-scoped workers. Returning, including exceptionally, means every started thread has exited. */
internal object FileBatchRunner {
    /** Results in input order, including terminal job failures. Null slots have no result.
     * [interruption] carries the caller's cleared interrupt; the caller must restore it after delivery.
     */
    data class Batch<R : Any>(val results: List<R?>, val failures: List<Throwable>, val interruption: InterruptedException?)

    fun <T, R : Any, S : AutoCloseable> run(
        inputs: List<T>, workers: Int, resource: () -> S,
        terminalFailure: (R) -> Throwable? = { null }, execute: (S, T) -> R,
    ): Batch<R> {
        require(workers > 0)
        if (Thread.interrupted()) {
            return Batch(List(inputs.size) { null }, emptyList(), InterruptedException("File verification interrupted"))
        }
        val next = AtomicInteger()
        val stopped = AtomicBoolean()
        val results = AtomicReferenceArray<R>(inputs.size)
        val failures = ConcurrentLinkedQueue<Throwable>()
        val workersToJoin = Array(minOf(workers, inputs.size)) { WorkerSlot() }
        val work = { slot: WorkerSlot ->
            resource().use { owned ->
                while (!stopped.get()) {
                    val index = next.getAndIncrement()
                    if (index >= inputs.size) break
                    val result = execute(owned, inputs[index])
                    results.set(index, result)
                    val failure = terminalFailure(result)
                    if (failure != null) {
                        stopped.set(true)
                        slot.recordTerminal(failure)
                        break
                    }
                }
            }
        }
        for (slot in workersToJoin) {
            if (!slot.start(stopped, failures, work)) break
        }

        var interrupted: InterruptedException? = null
        fun recordInterruption(error: InterruptedException) {
            val first = interrupted
            if (first == null) interrupted = error else first.addSuppressed(error)
        }
        for (slot in workersToJoin) {
            val thread = slot.thread ?: break
            while (thread.isAlive) {
                val error = join(thread)
                if (error != null) {
                    recordInterruption(error)
                    stopped.set(true)
                }
            }
        }
        if (Thread.interrupted()) recordInterruption(InterruptedException("File verification interrupted"))
        return Batch(inputs.indices.map { results.get(it) }, failures.toList(), interrupted)
    }

    private fun join(thread: Thread): InterruptedException? = try {
        thread.join()
        null
    } catch (error: InterruptedException) {
        error
    }

    /** Holds [work] only until the worker takes it, so that an exited thread does not keep the inputs reachable. */
    private class WorkerSlot {
        var thread: Thread? = null
            private set
        private var work: ((WorkerSlot) -> Unit)? = null
        private var interrupted = false

        fun start(stopped: AtomicBoolean, failures: ConcurrentLinkedQueue<Throwable>, work: (WorkerSlot) -> Unit): Boolean = try {
            this.work = work
            val worker = Thread({
                try {
                    val taken = takeWork()
                    taken(this)
                } catch (error: Throwable) {
                    failures.add(error)
                    stopped.set(true)
                    if (error is InterruptedException) interrupted = true
                } finally {
                    if (interrupted) Thread.currentThread().interrupt()
                }
            }, "formver-file-worker")
            thread = worker
            worker.start()
            true
        } catch (error: Throwable) {
            failures.add(error)
            stopped.set(true)
            false
        }

        private fun takeWork(): (WorkerSlot) -> Unit {
            val taken = checkNotNull(work)
            work = null
            return taken
        }

        fun recordTerminal(error: Throwable) {
            interrupted = Thread.interrupted() || error is InterruptedException
        }
    }
}
