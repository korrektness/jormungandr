/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirDelegateFieldSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFieldSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.types.ConeClassLikeType
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.unwrapSubstitutionOverrides
import org.jetbrains.kotlin.formver.common.isLibraryDeclaration
import org.jetbrains.kotlin.formver.core.isLemma
import org.jetbrains.kotlin.formver.core.isPure
import org.jetbrains.kotlin.formver.intrinsics.plugin.isIntrinsicArraySize
import org.jetbrains.kotlin.formver.intrinsics.plugin.primitiveArrayClassIds
import org.jetbrains.kotlin.formver.uniqueness.plugin.isGuaranteedDefault
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.StandardClassIds

/**
 * What an operation may change about the objects that the function does not own. Only the functions of this file give an
 * effect with evidence. An effect does not say whether a callee may keep an operand; the operand's mode does.
 */
sealed interface Effect {
    /** Why the facts about these objects survive the operation, or `null` where it may change any of them. */
    val evidence: Evidence?

    /** The effect of an operation about which nothing is known. */
    data object Unknown : Effect {
        override val evidence: Evidence? get() = null
    }
}

private data class ProvenEffect(override val evidence: Evidence) : Effect

/** Why an operation changes no `var` property and no array element of an existing object that the function does not own. */
enum class Evidence {
    /** The callee is a lemma or `@Pure`. */
    PURE_TARGET,

    /** A constructor that writes only new objects. */
    PLAIN_CONSTRUCTION,

    /**
     * An access that [runsOnlyLibraryCode]. It may change library objects, such as the list that it is called on.
     */
    LIBRARY_CODE,

    /** A library callable that only computes a plain value or creates an array. */
    PLAIN_VALUES,

    /** A property access that runs no code of the program and sees no write of another thread. */
    STORED_ACCESS,

    /** The language itself raises an exception, as a failed cast or `throw` does. */
    THROW,

    /**
     * The step that hands the operands of `==` to the comparison that follows. It changes nothing but what the shared state says
     * about the operands.
     */
    GENERATED_COMPARISON,
}

internal val Effect.keepsSharedState: Boolean
    get() = evidence != null

private fun Evidence.takeAsEffectIf(holds: Boolean): Effect = if (holds) ProvenEffect(this) else Effect.Unknown

/** The effect of raising an exception that exists or that the language creates. */
internal val throwEffect: Effect = ProvenEffect(Evidence.THROW)

/** The effect of handing operands to a comparison, whose own code has its own effect. */
internal val generatedComparisonEffect: Effect = ProvenEffect(Evidence.GENERATED_COMPARISON)

/** The effect of [this] access as far as its receiver, and not only its callee, decides it. See [runsOnlyLibraryCode]. */
internal fun FirQualifiedAccessExpression.callEffect(session: FirSession): Effect =
    Evidence.LIBRARY_CODE.takeAsEffectIf(runsOnlyLibraryCode(session))

/** The effect that every call of [this] function without a `changes` clause has. */
internal fun FirFunctionSymbol<*>.calleeEffect(session: FirSession): Effect = when {
    this is FirConstructorSymbol -> Evidence.PLAIN_CONSTRUCTION.takeAsEffectIf(onlyInitializes(session))
    isLemma(session) -> ProvenEffect(Evidence.PURE_TARGET)
    isArrayFactory() -> ProvenEffect(Evidence.PLAIN_VALUES)
    else -> plainValueEffect()
}

/**
 * The effect of a call of [this] constructor in a program with owner marks, where it keeps the shared state only if it
 * [constructsQuietly].
 */
internal fun FirConstructorSymbol.markedConstructionEffect(session: FirSession): Effect =
    Evidence.PLAIN_CONSTRUCTION.takeAsEffectIf(constructsQuietly(session))

/**
 * The effect of the call of [this] constructor of a library class that initializes an object of its source subclass
 * [constructed]. It has evidence where the constructor [runsNoProgramCode].
 */
internal fun FirConstructorSymbol.superclassCallEffect(constructed: FirClassSymbol<*>, session: FirSession): Effect =
    Evidence.PLAIN_CONSTRUCTION.takeAsEffectIf(runsNoProgramCode(constructed, session))

/** The library classes whose properties are known to be stored and to have default accessors. */
private val storedLibraryClasses: Set<ClassId> = listOf(
    "String", "Array", "BooleanArray", "CharArray", "ByteArray", "ShortArray", "IntArray", "LongArray", "FloatArray", "DoubleArray",
    "Pair", "Triple", "Enum", "collections.IndexedValue", "ranges.IntProgression", "ranges.LongProgression", "ranges.CharProgression",
).map { ClassId.topLevel(FqName("kotlin.$it")) }.toSet()

/**
 * The properties of bundled models that run no code of the program on an owned receiver, which is an object of a library
 * class because the program constructs the objects of its own collection classes as shared.
 */
private val ownedModelProperties: Set<CallableId> = FqName("kotlin.collections").let { collections ->
    listOf("Collection", "List", "Set", "Map", "ArrayDeque")
        .map { CallableId(ClassId(collections, Name.identifier(it)), Name.identifier("size")) }.toSet() +
        listOf("lastIndex", "indices").map { CallableId(collections, Name.identifier(it)) }
}

/** The Java fields that are not final but known not to be volatile. */
private val plainJavaFields: Set<CallableId> =
    setOf(CallableId(ClassId.topLevel(FqName("java.util.AbstractList")), Name.identifier("modCount")))

/**
 * The effect of an access of [this] property, Java field or delegate, whatever the runtime class of its receiver. It has
 * evidence where the access is known to run no code of the program and to see no write of another thread:
 * - for a stored property of the program with default accessors that nothing overrides or delegates, and for an abstract
 *   property whose [storedSealedImplementations] are such properties;
 * - for a `@Pure` property of the program that nothing overrides or delegates;
 * - for a Java field that is final or one of [plainJavaFields], and for the storage of a delegate;
 * - for a library property with a [plainValueEffect] or in one of [storedLibraryClasses], and for an [isIntrinsicArraySize];
 * - where [receiverOwned] says that the function owns the receiver, also for [ownedModelProperties] and for a stored
 *   property that is `@Volatile` or has a `@Synchronized` default accessor, since no other thread reaches the object.
 *
 * A property that is inherited from a generic class or read through a type argument is judged by its original declaration.
 */
internal fun FirCallableSymbol<*>.accessEffect(session: FirSession, receiverOwned: Boolean = false): Effect {
    if (this is FirDelegateFieldSymbol) return ProvenEffect(Evidence.STORED_ACCESS)
    if (this is FirFieldSymbol)
        return Evidence.STORED_ACCESS.takeAsEffectIf(isVal || unwrapFakeOverrides().callableId in plainJavaFields)
    if (this !is FirPropertySymbol) return Effect.Unknown
    val original = unwrapSubstitutionOverrides()
    if (original != this) return original.accessEffect(session, receiverOwned)
    if (receiverOwned && isGuaranteedDefault(session)) return ProvenEffect(Evidence.STORED_ACCESS)
    if (synchronizesThreads(session)) return Effect.Unknown
    if (!isLibraryDeclaration()) return when {
        isGuaranteedDefault(session) || storedSealedImplementations(session) != null -> ProvenEffect(Evidence.STORED_ACCESS)
        else -> Evidence.PURE_TARGET.takeAsEffectIf(isPure(session) && hasOneImplementation(session))
    }
    val id = unwrapFakeOverrides().callableId
    return when {
        id?.classId in storedLibraryClasses || isIntrinsicArraySize(session) || receiverOwned && id in ownedModelProperties ->
            ProvenEffect(Evidence.STORED_ACCESS)
        else -> plainValueEffect()
    }
}

private val valuePackages = listOf("kotlin", "kotlin.math", "kotlin.ranges", "kotlin.text").map(::FqName)

private val zeroedArrayClassIds: Set<ClassId> = primitiveArrayClassIds + StandardClassIds.primitiveArrayTypeByElementType.values

/** Whether [this] is the constructor of a primitive array that takes only the size, such as `ByteArray(n)`. */
private fun FirConstructorSymbol.allocatesZeroedArray(): Boolean =
    callableId.classId in zeroedArrayClassIds &&
            (valueParameterSymbols.singleOrNull()?.resolvedReturnType as? ConeClassLikeType)?.lookupTag?.classId == StandardClassIds.Int

/**
 * The effect of a library callable that takes and gives only plain values. It has evidence for a constructor that
 * [allocatesZeroedArray], and for a function or property that is top-level or final, in one of [valuePackages], and whose
 * receivers, parameters and result have types that are [isPlainValue].
 */
internal fun FirCallableSymbol<*>.plainValueEffect(): Effect = Evidence.PLAIN_VALUES.takeAsEffectIf(takesOnlyPlainValues())

private fun FirCallableSymbol<*>.takesOnlyPlainValues(): Boolean {
    if (!isLibraryDeclaration()) return false
    if (this is FirConstructorSymbol) return allocatesZeroedArray()
    val id = callableId ?: return false
    if (id.packageName !in valuePackages || typeParameterSymbols.isNotEmpty()) return false
    if (contextParameterSymbols.isNotEmpty()) return false
    val parameters = (this as? FirFunctionSymbol<*>)?.valueParameterSymbols.orEmpty()
    if (parameters.any { it.isVararg }) return false
    val types = listOfNotNull(dispatchReceiverType, resolvedReceiverType, resolvedReturnType) + parameters.map { it.resolvedReturnType }
    return types.all { it.isPlainValue }
}
