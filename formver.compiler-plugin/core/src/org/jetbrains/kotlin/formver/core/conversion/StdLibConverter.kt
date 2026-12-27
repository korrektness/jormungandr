/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.core.embeddings.callables.FunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.And
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.GeIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.GtIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.Implies
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.LeIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.Or
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.isMarkedNullable
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.formver.common.isLibraryDeclaration
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.StringLength
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.SubIntInt
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.name.StandardClassIds

private val stringType = buildType { string() }
private val intType = buildType { int() }

/**
 * The `kotlin.text` extensions take any `CharSequence`, but only a `String` has a length in Viper,
 * so their postconditions apply when the receiver is a `String`.
 */
private fun FunctionSignature.ifStringReceiver(property: (ExpEmbedding) -> ExpEmbedding): ExpEmbedding {
    val receiver = extensionReceiver!!
    return Implies(Is(receiver, stringType), property(StringLength(receiver.withType(stringType))))
}

/**
 * The result of `minOf`/`maxOf` on `Int` arguments is one of the arguments and is ordered against each of them
 * by [bound]. Overloads on other types get no specification.
 */
private fun NamedFunctionSignature.extremumPostconditions(
    returnVariable: VariableEmbedding,
    bound: (ExpEmbedding, ExpEmbedding) -> ExpEmbedding,
): List<ExpEmbedding> {
    val isOneOfArgs = formalArgs.map<_, ExpEmbedding> { EqCmp(returnVariable, it) }.reduce { acc, eq -> Or(acc, eq) }
    return listOf(isOneOfArgs) + formalArgs.map { bound(returnVariable, it) }
}

private fun NamedFunctionSignature.emptinessPostconditions(
    result: VariableEmbedding,
    holds: (ExpEmbedding) -> ExpEmbedding,
): List<ExpEmbedding> = listOf(ifStringReceiver { length -> EqCmp(result, holds(length)) })

/** The getter of the extension property `lastIndex`, whose embedding returns `Any?`. */
private fun NamedFunctionSignature.lastIndexPostconditions(result: VariableEmbedding): List<ExpEmbedding> =
    listOf(ifStringReceiver { length ->
        And(
            Is(result, intType),
            EqCmp(result.withType(intType), SubIntInt(length, IntLit(1))),
        )
    })

private fun NamedFunctionSignature.repeatPostconditions(result: VariableEmbedding): List<ExpEmbedding> {
    val countArg = params[0]
    val widen = IntegerOperators.unary.getValue(IntegerOperators.Unary(IntegerKind.Int, "toLong", IntegerKind.Long))
    val multiply = IntegerOperators.binary.getValue(
        IntegerOperators.Binary(IntegerKind.Long, IntegerKind.Long, "times", IntegerKind.Long)
    )
    // Widen the length calculation so the contract is defined for all Int counts.
    return listOf(ifStringReceiver { length ->
        Implies(
            GeIntInt(countArg, IntLit(0)),
            EqCmp(widen(StringLength(result)), multiply(widen(length), widen(countArg))),
        )
    })
}

/**
 * The result of `indexOf` or `lastIndexOf`, searching a `String` for a `Char` or `String` needle from `startIndex`
 * (`ignoreCase` does not change it): -1, or an index at which the needle fits, on the searched side of `startIndex`.
 * An empty needle fits at `length`, and a forward search finds it below a `startIndex` past the end.
 */
private fun NamedFunctionSignature.indexSearchPostconditions(result: VariableEmbedding, last: Boolean): List<ExpEmbedding> {
    val needle = params[0]
    val startIndex = params[1]
    val needleLength = if (needle.type == stringType) StringLength(needle) else IntLit(1)
    val side = if (last) LeIntInt(result, startIndex) else GeIntInt(result, startIndex)
    val sideOfStart = if (!last && needle.type == stringType) Or(side, EqCmp(needleLength, IntLit(0))) else side
    return listOf(ifStringReceiver { length ->
        And(
            GeIntInt(result, IntLit(-1)),
            Implies(GeIntInt(result, IntLit(0)), And(LeIntInt(result, SubIntInt(length, needleLength)), sideOfStart)),
        )
    })
}

internal enum class StdLibContract { MIN, MAX, EMPTY, NOT_EMPTY, LAST_INDEX, REPEAT, INDEX_OF, LAST_INDEX_OF }

private data class LibrarySignature(
    val receiver: ClassId?, val result: ClassId, val parameters: List<ClassId>?,
)

private val contracts = with(StandardClassIds) {
    val extrema = setOf(LibrarySignature(null, Int, listOf(Int, Int)), LibrarySignature(null, Int, listOf(Int, Int, Int)))
    val emptiness = setOf(LibrarySignature(CharSequence, Boolean, emptyList()))
    val search = setOf(Char, String).mapTo(mutableSetOf()) { LibrarySignature(CharSequence, Int, listOf(it, Int, Boolean)) }
    mapOf(
        "kotlin.comparisons.minOf" to (StdLibContract.MIN to extrema),
        "kotlin.comparisons.maxOf" to (StdLibContract.MAX to extrema),
        "kotlin.text.isEmpty" to (StdLibContract.EMPTY to emptiness),
        "kotlin.text.isNotEmpty" to (StdLibContract.NOT_EMPTY to emptiness),
        "kotlin.text.lastIndex" to (StdLibContract.LAST_INDEX to setOf(LibrarySignature(CharSequence, Int, null))),
        "kotlin.text.repeat" to (StdLibContract.REPEAT to setOf(LibrarySignature(CharSequence, String, listOf(Int)))),
        "kotlin.text.indexOf" to (StdLibContract.INDEX_OF to search),
        "kotlin.text.lastIndexOf" to (StdLibContract.LAST_INDEX_OF to search),
    )
}

private fun ConeKotlinType.nonNullClass(): ClassId? = if (isMarkedNullable) null else classId

/** The built-in contract of this library declaration, independent of its Viper name and the types at a call site. */
internal fun FirCallableSymbol<*>.stdLibContract(): StdLibContract? {
    val id = callableId?.takeIf { it.classId == null } ?: return null
    val (contract, signatures) = contracts[id.asSingleFqName().asString()] ?: return null
    if (!isLibraryDeclaration() || contextParameterSymbols.isNotEmpty() || typeParameterSymbols.isNotEmpty()) return null
    val receiver = resolvedReceiverTypeRef?.let { it.coneType.nonNullClass() ?: return null }
    val result = resolvedReturnType.nonNullClass() ?: return null
    val parameters = when {
        this is FirNamedFunctionSymbol && !resolvedStatus.isSuspend ->
            valueParameterSymbols.map { it.resolvedReturnType.nonNullClass() ?: return null }
        this is FirPropertySymbol && isVal -> null
        else -> return null
    }
    return contract.takeIf { LibrarySignature(receiver, result, parameters) in signatures }
}

internal fun NamedFunctionSignature.stdLibPostconditions(declaration: FirCallableSymbol<*>?): List<ExpEmbedding> =
    when (declaration?.stdLibContract()) {
        StdLibContract.MIN -> extremumPostconditions(returns) { r, a -> LeIntInt(r, a) }
        StdLibContract.MAX -> extremumPostconditions(returns) { r, a -> GeIntInt(r, a) }
        StdLibContract.EMPTY -> emptinessPostconditions(returns) { length -> EqCmp(length, IntLit(0)) }
        StdLibContract.NOT_EMPTY -> emptinessPostconditions(returns) { length -> GtIntInt(length, IntLit(0)) }
        StdLibContract.LAST_INDEX -> lastIndexPostconditions(returns)
        StdLibContract.REPEAT -> repeatPostconditions(returns)
        StdLibContract.INDEX_OF -> indexSearchPostconditions(returns, last = false)
        StdLibContract.LAST_INDEX_OF -> indexSearchPostconditions(returns, last = true)
        null -> emptyList()
    }
