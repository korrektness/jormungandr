/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.plugin

annotation class NeverConvert
annotation class NeverVerify
annotation class DumpExpEmbeddings

/**
 * Marks values of the annotated type as uniquely referenced, as in `x: @Unique Node` or `fun f(): @Unique Node`.
 *
 * On a member function, marks its dispatch receiver `this` as uniquely referenced, as in `@Unique fun reset()`.
 */
@Target(AnnotationTarget.TYPE, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY_GETTER)
annotation class Unique

/**
 * Marks values of the annotated type as borrowed for the duration of a call, as in `x: @Borrowed @Unique Node`.
 *
 * On a member function, marks its dispatch receiver `this` as borrowed, as in `@Borrowed @Unique fun size()`.
 */
@Target(AnnotationTarget.TYPE, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY_GETTER)
annotation class Borrowed

/**
 * Marks an array parameter that takes a held array, which the function only reads; see "Held arrays" in
 * SPECIFICATIONS.md. It borrows the argument.
 */
@Target(AnnotationTarget.TYPE)
annotation class Held

/** Marks a class whose objects say who may still change the objects that carry them; see "Owner marks" in SPECIFICATIONS.md. */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.BINARY)
annotation class OwnerToken

/** Marks the property that holds the [OwnerToken] object of the owner of this object; see "Owner marks" in SPECIFICATIONS.md. */
@Target(AnnotationTarget.PROPERTY)
@Retention(AnnotationRetention.BINARY)
annotation class OwnerMark

/** Marks a shared collection that nothing modifies any more; see "Immutable collections" in SPECIFICATIONS.md. */
@Target(AnnotationTarget.TYPE)
annotation class Immutable

/** Marks a pure function, observer or callback parameter type; see "Pure functions and specifications" in SPECIFICATIONS.md. */
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.TYPE)
annotation class Pure

/**
 * Marks a top-level `expect` function, and each `actual` of it, that runs its function argument at most once and changes
 * nothing else; see "Functions that only run their argument" in SPECIFICATIONS.md.
 */
@Target(AnnotationTarget.FUNCTION)
annotation class OnlyRunsArgument

/** Selects checked integer operations; see "Integer arithmetic" in SPECIFICATIONS.md. */
@Target(
    AnnotationTarget.FUNCTION, AnnotationTarget.CLASS, AnnotationTarget.FILE,
    AnnotationTarget.PROPERTY, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.VALUE_PARAMETER,
)
@Retention(AnnotationRetention.BINARY)
annotation class OverflowSensitive

/** Selects wrapping Int addition, subtraction, multiplication and negation; see "Integer arithmetic" in SPECIFICATIONS.md. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.BINARY)
annotation class WrappingIntArithmetic

/** Selects wrapping Long arithmetic; see "Integer arithmetic" in SPECIFICATIONS.md. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.BINARY)
annotation class WrappingLongArithmetic

/** Selects truncating narrowing conversions; see "Integer arithmetic" in SPECIFICATIONS.md. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.BINARY)
annotation class WrappingNarrowing

/** Selects the pointwise encoding of array element writes; see "Primitive arrays" in SPECIFICATIONS.md. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.BINARY)
annotation class PointwiseArrayWrites

/**
 * Marks a class whose `equals` and `hashCode` SnaKt checks against the equality laws, or a function or class type
 * parameter that stands only for types with known equality; see "Lawful equality" in SPECIFICATIONS.md.
 */
@Target(AnnotationTarget.CLASS, AnnotationTarget.TYPE_PARAMETER)
@Retention(AnnotationRetention.BINARY)
annotation class LawfulEquality

/** Trusts the natural ordering used through a self-bounded `Comparable<T>`; see "Natural ordering" in SPECIFICATIONS.md. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.BINARY)
annotation class TrustedComparable

/** Marks a callable ghost observer; see "Callable specifications" in SPECIFICATIONS.md. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.BINARY)
annotation class GhostObserver

/** See "Class laws" in SPECIFICATIONS.md. */
@Target(AnnotationTarget.PROPERTY)
@Retention(AnnotationRetention.BINARY)
annotation class LawBound

/** Marks a law; see "Interface laws" and "Class laws" in SPECIFICATIONS.md. */
@Target(AnnotationTarget.FUNCTION)
annotation class Law

/** Marks a function that only proves its postconditions and is never run; see "Lemmas" in SPECIFICATIONS.md. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.BINARY)
annotation class Lemma

/**
 * Disables automatic permission management for the annotated element.
 *
 * On a class, the automatic folding, unfolding, and havoc of that class's uniqueness predicate
 * are turned off, leaving its permissions to be managed explicitly.
 *
 * On a property, the same holds for its backing field. It has no effect on a property that has a custom accessor, is delegated
 * or can be overridden.
 */
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.CLASS)
annotation class Manual

/** Gives the member [name] the specification in this function; see "Specifications beside a member" in SPECIFICATIONS.md. */
@Target(AnnotationTarget.FUNCTION)
annotation class SpecOf(val name: String)

/** Binds an interface model to a dependency class; see "External specifications" in SPECIFICATIONS.md. */
@Target(AnnotationTarget.CLASS)
annotation class ExternalSpec(val target: String)

/** Binds a top-level model function to a dependency function, including extensions. */
@Target(AnnotationTarget.FUNCTION)
annotation class ExternalFunction(val target: String)

/** Binds a top-level model function to a dependency constructor; see "External specifications" in SPECIFICATIONS.md. */
@Target(AnnotationTarget.FUNCTION)
annotation class ExternalConstructor(val target: String)

/** Binds a top-level model property to a dependency property, including extensions. */
@Target(AnnotationTarget.PROPERTY)
annotation class ExternalProperty(val target: String)

/**
 * Marks a declaration that SnaKt verified in the compilation that produced it. SnaKt adds it to compiled output; see
 * "External specifications" in SPECIFICATIONS.md for what it changes.
 */
@Target(
    AnnotationTarget.CLASS, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.PROPERTY_GETTER,
    AnnotationTarget.PROPERTY_SETTER,
)
@Retention(AnnotationRetention.BINARY)
annotation class Verified

/** Selects the dependency member name for a mirrored model member. */
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
annotation class ExternalMember(val target: String)
