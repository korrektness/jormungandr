/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.plugin

private class FormverFunctionCalledInRuntimeException(offendingFunction: String) :
    RuntimeException("Function `$offendingFunction` should never be called in runtime.")

/**
 * Built-in function used to mark a boolean predicate to be verified in Viper.
 * The `formver` plugin removes its calls, with their arguments, from compiled code.
 */
fun verify(@Suppress("UNUSED_PARAMETER") vararg predicates: Boolean) = Unit

/**
 * Requests that Viper cannot prove [predicate] at this point. The predicate follows the
 * specification restrictions of [verify]. At runtime this function does nothing.
 */
/**
 * Checks the calls of `verify`, `refute` and lemmas in [body] where the block stands. The block is never run, even in a
 * build without SnaKt; see "Lemmas" in SPECIFICATIONS.md.
 */
fun proof(@Suppress("UNUSED_PARAMETER") body: () -> Unit) = Unit

fun refute(@Suppress("UNUSED_PARAMETER") predicate: Boolean) = Unit

infix fun Boolean.implies(other: Boolean) = !this || other

fun loopInvariants(@Suppress("UNUSED_PARAMETER") body: () -> Unit) = Unit

fun <E> loopInvariants(@Suppress("UNUSED_PARAMETER") body: (IterationSequence<E>) -> Unit) = Unit

/**
 * The conditions that callers prove and the body assumes. The block is the first statement of a function or secondary
 * constructor, or of the first `init` block of a class for its primary constructor. The `formver` plugin removes its calls
 * from compiled code; see "Preconditions and Postconditions" in SPECIFICATIONS.md.
 */
fun preconditions(@Suppress("UNUSED_PARAMETER") body: () -> Unit) = Unit

/**
 * The termination measure of a function or a loop, compared lexicographically; see "Termination of pure functions" and
 * "Termination of functions and loops" in SPECIFICATIONS.md. Usable in a function's [preconditions] block and in a
 * loop's [loopInvariants] block.
 */
fun decreases(@Suppress("UNUSED_PARAMETER") vararg measures: Any?) = Unit

fun <T> postconditions(@Suppress("UNUSED_PARAMETER") body: (T) -> Unit) = Unit

/**
 * States that the function changes no shared object that exists when it is called, except [objects]; see "Frames of shared
 * objects" in SPECIFICATIONS.md. A statement of the function's [postconditions] block.
 */
fun changes(@Suppress("UNUSED_PARAMETER") vararg objects: Any?) = Unit

/**
 * The condition under which the function may throw, read in the function's entry state; see "Exceptions" in
 * SPECIFICATIONS.md. Written after the function's [preconditions] and [postconditions] blocks.
 */
fun throwsOnlyIf(@Suppress("UNUSED_PARAMETER") body: () -> Unit) = Unit

/** Specifies the state on exit with an exception of exact class [E]. */
fun <E : Throwable> exceptionalPostconditions(@Suppress("UNUSED_PARAMETER") body: (E) -> Unit) = Unit

/** Placeholder body for [GhostObserver]; see "Callable specifications" in SPECIFICATIONS.md. */
fun <T> ghostObserver(): T = throw FormverFunctionCalledInRuntimeException("ghostObserver")

/** Binds callable ghost observers; see "Callable specifications" in SPECIFICATIONS.md. */
fun <S : Any> exposes(
    @Suppress("UNUSED_PARAMETER") spec: kotlin.reflect.KClass<S>,
    @Suppress("UNUSED_PARAMETER") body: (@Unique S).() -> Unit,
) = Unit


fun <T> forAll(@Suppress("UNUSED_PARAMETER") body: InvariantBuilder.(T) -> Unit): Boolean =
    throw FormverFunctionCalledInRuntimeException("forAll")


/**
 * Asserts that there exists a value of type [T] satisfying the predicate in [body].
 */
fun <T> exists(@Suppress("UNUSED_PARAMETER") body: InvariantBuilder.(T) -> Unit): Boolean =
    throw FormverFunctionCalledInRuntimeException("exists")


fun <T> old(@Suppress("UNUSED_PARAMETER") body: T): T =
    throw FormverFunctionCalledInRuntimeException("old")

/** Whether an object holds [token] in its token slot now; see "Owner marks" in SPECIFICATIONS.md. Usable only in specifications. */
fun live(@Suppress("UNUSED_PARAMETER") token: Any?): Boolean =
    throw FormverFunctionCalledInRuntimeException("live")

/** Whether the owner mark of [value] is not [live], as for a value without one; see "Owner marks" in SPECIFICATIONS.md. Usable only in specifications. */
fun frozen(@Suppress("UNUSED_PARAMETER") value: Any?): Boolean =
    throw FormverFunctionCalledInRuntimeException("frozen")


/**
 * Requests access permission to the field denoted by [path] in a pre- or postcondition.
 *
 * [path] must be a field access such as `x.a`. The optional [permission] selects how much
 * permission is requested; use [write] for full (the default) or [read] for a read-only
 * (wildcard) fraction.
 */
fun acc(
    @Suppress("UNUSED_PARAMETER") path: Any?,
    @Suppress("UNUSED_PARAMETER") permission: Permission? = null
): Boolean =
    throw FormverFunctionCalledInRuntimeException("acc")

/**
 * An amount of permission to a location, such as full ([write]) or read-only ([read]).
 */
interface Permission

/**
 * A verification predicate over [exp].
 */
abstract class Predicate(val exp: Any)

/**
 * Denotes a read-only (wildcard) permission amount. Only meaningful as the second argument of [acc].
 */
fun read(): Permission =
    throw FormverFunctionCalledInRuntimeException("read")

/**
 * Denotes a full (write) permission amount. Only meaningful as the second argument of [acc].
 */
fun write(): Permission =
    throw FormverFunctionCalledInRuntimeException("write")

/**
 * The uniqueness predicate of [data]: exclusive access to [data] and its fields.
 */
data class UniquePred(val data: Any) : Predicate(data)

/**
 * Exchanges [exp] for access to its body, exposing the underlying fields. The inverse of [fold].
 *
 * [permission] is the amount of the predicate to unfold, defaulting to full ([write]).
 */
fun unfold(
    @Suppress("UNUSED_PARAMETER") exp: Predicate,
    @Suppress("UNUSED_PARAMETER") permission: Permission? = null
): Unit =
    throw FormverFunctionCalledInRuntimeException("unfold")

/**
 * Exchanges access to [exp]'s body for the predicate itself. The inverse of [unfold].
 *
 * [permission] is the amount of the predicate to fold, defaulting to full ([write]).
 */
fun fold(
    @Suppress("UNUSED_PARAMETER") exp: Predicate,
    @Suppress("UNUSED_PARAMETER") permission: Permission? = null
): Unit = throw FormverFunctionCalledInRuntimeException("fold")

class InvariantBuilder {
    /**
     * Specifies trigger expressions for quantifiers.
     * This function should be called within a `forAll` or `exists` block to provide user-defined
     * triggers for SMT solver guidance.
     */
    fun triggers(@Suppress("UNUSED_PARAMETER") vararg expressions: Any?): Unit =
        throw FormverFunctionCalledInRuntimeException("triggers")
}

/**
 * The elements of a collection counted with multiplicity, compared with `==`. Usable only in specifications and
 * `@Pure` functions. The element type must be `Int`.
 */
class Multiset<T> private constructor() {
    /** Multiset union: the counts add up. */
    operator fun plus(@Suppress("UNUSED_PARAMETER") other: Multiset<T>): Multiset<T> =
        throw FormverFunctionCalledInRuntimeException("Multiset.plus")

    /** Multiset difference: counts subtract, never below zero. */
    operator fun minus(@Suppress("UNUSED_PARAMETER") other: Multiset<T>): Multiset<T> =
        throw FormverFunctionCalledInRuntimeException("Multiset.minus")

    /** The number of occurrences of [element]. */
    fun count(@Suppress("UNUSED_PARAMETER") element: T): Int =
        throw FormverFunctionCalledInRuntimeException("Multiset.count")

    operator fun contains(@Suppress("UNUSED_PARAMETER") element: T): Boolean =
        throw FormverFunctionCalledInRuntimeException("Multiset.contains")

    /** The number of elements, counted with multiplicity. */
    val size: Int
        get() = throw FormverFunctionCalledInRuntimeException("Multiset.size")
}

/** The iteration observation of [collection]; see "Collection iteration" in SPECIFICATIONS.md. */
fun <T> iterationSequence(@Suppress("UNUSED_PARAMETER") collection: @Borrowed Iterable<T>): IterationSequence<T> =
    throw FormverFunctionCalledInRuntimeException("iterationSequence")

/** The entry iteration observation of [map]; see "Collection iteration" in SPECIFICATIONS.md. */
fun <K, V> iterationSequence(@Suppress("UNUSED_PARAMETER") map: @Borrowed Map<K, V>): IterationSequence<Map.Entry<K, V>> =
    throw FormverFunctionCalledInRuntimeException("iterationSequence")

/** Immutable iteration observations; see "Collection iteration" in SPECIFICATIONS.md. */
class IterationSequence<out T> private constructor() {
    val size: Int
        get() = throw FormverFunctionCalledInRuntimeException("IterationSequence.size")

    operator fun get(@Suppress("UNUSED_PARAMETER") index: Int): T =
        throw FormverFunctionCalledInRuntimeException("IterationSequence.get")

    operator fun contains(@Suppress("UNUSED_PARAMETER") element: @UnsafeVariance T): Boolean =
        throw FormverFunctionCalledInRuntimeException("IterationSequence.contains")

    fun take(@Suppress("UNUSED_PARAMETER") size: Int): IterationSequence<T> =
        throw FormverFunctionCalledInRuntimeException("IterationSequence.take")

    /** The elements after the first [size]. */
    fun drop(@Suppress("UNUSED_PARAMETER") size: Int): IterationSequence<T> =
        throw FormverFunctionCalledInRuntimeException("IterationSequence.drop")

    /** The elements of this sequence followed by those of [other]. */
    operator fun plus(@Suppress("UNUSED_PARAMETER") other: IterationSequence<@UnsafeVariance T>): IterationSequence<T> =
        throw FormverFunctionCalledInRuntimeException("IterationSequence.plus")
}

fun <T> iterationSequenceOf(@Suppress("UNUSED_PARAMETER") vararg elements: T): IterationSequence<T> =
    throw FormverFunctionCalledInRuntimeException("iterationSequenceOf")

fun <T> multisetOf(@Suppress("UNUSED_PARAMETER") vararg elements: T): Multiset<T> =
    throw FormverFunctionCalledInRuntimeException("multisetOf")

/** The elements of [arr], order forgotten. Reading them needs [arr] to be `@Unique`. */
fun contents(@Suppress("UNUSED_PARAMETER") arr: @Borrowed IntArray): Multiset<Int> =
    throw FormverFunctionCalledInRuntimeException("contents")
