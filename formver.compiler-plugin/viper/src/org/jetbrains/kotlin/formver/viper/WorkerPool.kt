package org.jetbrains.kotlin.formver.viper

import org.apache.commons.pool2.BasePooledObjectFactory
import org.apache.commons.pool2.PooledObject
import org.apache.commons.pool2.impl.DefaultPooledObject
import org.apache.commons.pool2.impl.GenericObjectPool
import scala.jdk.javaapi.CollectionConverters
import viper.silicon.verifier.VerificationPoolManager
import viper.silicon.verifier.WorkerVerifier
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.TimeUnit

private const val SHUTDOWN_SECONDS = 10L

/**
 * Ends all work on the last program, including methods that are still being verified because the verification of another one
 * threw an exception. Leaves one worker, which has to be reset before it is used.
 */
internal fun VerificationPoolManager.endProgram() {
    val workers = workers()
    val threads = threadPool()
    threads.shutdownNow()
    workers.forEach { it.stop() }
    check(threads.awaitTermination(SHUTDOWN_SECONDS, TimeUnit.SECONDS)) {
        "Silicon's ${workers.size} worker threads did not end within $SHUTDOWN_SECONDS seconds."
    }
    use(workers.take(1))
}

/**
 * Starts workers from [createWorker], which gets the worker's number, counted from 1, until there are [count].
 * Call this before the first method of a program is queued.
 */
internal fun VerificationPoolManager.growTo(count: Int, createWorker: (Int) -> WorkerVerifier) {
    val workers = workers()
    if (workers.size >= count) return
    val added = (workers.size + 1..count).map(createWorker)
    use(workers + added)
    added.forEach { it.start() }
}

/** Replaces the started workers, none of which has been used, by as many started workers from [createWorker], numbered from 1. */
internal fun VerificationPoolManager.replaceWorkers(createWorker: (Int) -> WorkerVerifier) {
    val original = workers()
    original.forEach { it.stop() }
    val replacements = (1..original.size).map(createWorker)
    use(replacements)
    replacements.forEach { it.start() }
}

private fun VerificationPoolManager.workers(): List<WorkerVerifier> = CollectionConverters.asJava(workerVerifiers()).toList()

private fun VerificationPoolManager.use(workers: List<WorkerVerifier>) {
    threadPool().shutdown()
    workerVerifierPool().close()
    `workerVerifiers_$eq`(workers.toScalaSeq())
    `workerVerifierPool_$eq`(poolOf(workers))
    `threadPool_$eq`(ForkJoinPool(workers.size, WorkerBorrowingForkJoinThreadFactory(), null, false))
}

private fun poolOf(workers: List<WorkerVerifier>): GenericObjectPool<WorkerVerifier> {
    val remaining = workers.iterator()
    val factory = object : BasePooledObjectFactory<WorkerVerifier>() {
        override fun create(): WorkerVerifier = remaining.next()
        override fun wrap(worker: WorkerVerifier): PooledObject<WorkerVerifier> = DefaultPooledObject(worker)
    }
    return GenericObjectPool(factory).apply {
        maxTotal = workers.size
        maxIdle = workers.size
        addObjects(workers.size)
    }
}
