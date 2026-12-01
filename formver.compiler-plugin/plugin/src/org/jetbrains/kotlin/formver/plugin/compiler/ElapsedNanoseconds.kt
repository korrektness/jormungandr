package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.formver.plugin.Pure
import org.jetbrains.kotlin.formver.plugin.WrappingLongArithmetic

/**
 * Returns the difference between clock readings modulo 2^64, as a signed Long.
 * For a monotonic clock this is the elapsed time for intervals shorter than 2^63 nanoseconds.
 */
@Pure
@WrappingLongArithmetic
internal fun elapsedNanoseconds(start: Long, end: Long): Long = end - start
