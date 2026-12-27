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
import org.jetbrains.kotlin.formver.core.embeddings.types.IntTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.StringLength
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.SubIntInt
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.names.NameMatcher
import org.jetbrains.kotlin.formver.core.names.SpecialPackages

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
    if (formalArgs.any { it.type.pretype != IntTypeEmbedding }) return listOf()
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

private fun NamedFunctionSignature.comparisonsPostconditions(result: VariableEmbedding): List<ExpEmbedding> {
    NameMatcher.matchClassScope(name) {
        ifInComparisonsPkg {
            ifNoReceiver {
                ifFunctionName("minOf") { return extremumPostconditions(result) { r, a -> LeIntInt(r, a) } }
                ifFunctionName("maxOf") { return extremumPostconditions(result) { r, a -> GeIntInt(r, a) } }
            }
        }
        return listOf()
    }
}

private fun NamedFunctionSignature.textPostconditions(result: VariableEmbedding): List<ExpEmbedding> {
    NameMatcher.matchClassScope(name) {
        ifPackageName(SpecialPackages.text) {
            ifFunctionName("isEmpty") { return emptinessPostconditions(result) { length -> EqCmp(length, IntLit(0)) } }
            ifFunctionName("isNotEmpty") { return emptinessPostconditions(result) { length -> GtIntInt(length, IntLit(0)) } }
            ifExtensionGetterName("lastIndex") { return lastIndexPostconditions(result) }
            ifFunctionName("repeat") { return repeatPostconditions(result) }
            ifFunctionName("indexOf") { return indexSearchPostconditions(result, last = false) }
            ifFunctionName("lastIndexOf") { return indexSearchPostconditions(result, last = true) }
        }
        return listOf()
    }
}

/** The contracts that SnaKt attaches to a library function by its package and name. */
fun NamedFunctionSignature.stdLibPostconditions(returnVariable: VariableEmbedding): List<ExpEmbedding> =
    comparisonsPostconditions(returnVariable).ifEmpty { textPostconditions(returnVariable) }
