/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.common.hasUserModel
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirLiteralExpression
import org.jetbrains.kotlin.fir.expressions.argument
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.references.toResolvedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.types.isChar
import org.jetbrains.kotlin.fir.types.isInt
import org.jetbrains.kotlin.fir.types.isLong
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.And
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.LeCharChar
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.LeIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.LtCharChar
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.LtIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.Or
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.parameterArguments
import org.jetbrains.kotlin.formver.core.purity.isPure
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName

private val rangesPackage = FqName("kotlin.ranges")
private val intClassId = ClassId.topLevel(FqName("kotlin.Int"))
private val longClassId = ClassId.topLevel(FqName("kotlin.Long"))
private val charClassId = ClassId.topLevel(FqName("kotlin.Char"))

private fun FirExpression.integerKind(): IntegerKind? = when {
    resolvedType.isInt -> IntegerKind.Int
    resolvedType.isLong -> IntegerKind.Long
    else -> null
}

/** An operand of a range operation with its Kotlin integer width, or with `null` for a `Char`. */
private data class Operand(val expression: FirExpression, val kind: IntegerKind?)

private fun FirExpression.operand(): Operand? = when {
    resolvedType.isChar -> Operand(this, null)
    else -> integerKind()?.let { Operand(this, it) }
}

/**
 * `low..high`, `low..<high` or `low until high` on `Int` and `Long` ends or on two `Char` ends; [inclusive] tells whether
 * [high] is in it.
 */
private data class RangeLiteral(val low: Operand, val high: Operand, val inclusive: Boolean)

private fun FirExpression.rangeLiteral(session: FirSession): RangeLiteral? {
    val call = this as? FirFunctionCall ?: return null
    if (call.arguments.size != 1) return null
    val low = call.explicitReceiver?.operand() ?: return null
    val high = call.argument.operand()?.takeIf { (it.kind == null) == (low.kind == null) } ?: return null
    val id = call.toResolvedCallableSymbol()?.takeUnless { it.hasUserModel(session) }?.callableId ?: return null
    val name = id.callableName.asString()
    val inclusive = when {
        id.classId == intClassId || id.classId == longClassId || id.classId == charClassId -> when (name) {
            "rangeTo" -> true
            "rangeUntil" -> false
            else -> return null
        }
        id.classId == null && id.packageName == rangesPackage && name == "until" -> false
        else -> return null
    }
    return RangeLiteral(low, high, inclusive)
}

/** `a < b` or `a <= b` on operands of any integer widths, or on two `Char` operands, which have no width. */
private fun compare(a: ExpEmbedding, aKind: IntegerKind?, b: ExpEmbedding, bKind: IntegerKind?, strict: Boolean): ExpEmbedding {
    if (aKind == null || bKind == null) return if (strict) LtCharChar(a, b) else LeCharChar(a, b)
    if (aKind == IntegerKind.Int && bKind == IntegerKind.Int) return if (strict) LtIntInt(a, b) else LeIntInt(a, b)
    val comparison = IntegerOperators.binary.getValue(IntegerOperators.Binary(aKind, bKind, "compareTo", IntegerKind.Int))(a, b)
    return if (strict) LtIntInt(comparison, IntLit(0)) else LeIntInt(comparison, IntLit(0))
}

/**
 * Converts `x in r` on a range literal `r` (see [rangeLiteral]) with an `Int` or `Long` element, or a `Char` element in
 * a range of `Char`, to comparisons with its ends, evaluating the ends and then the element. Outside specifications and pure functions, the upper end may stay
 * unevaluated where [RangeTest.mayLeaveOutHigh] says so and the element is below the lower end. `x !in r` is the
 * negation of such a call.
 */
fun StmtConversionContext.convertRangeMembership(call: FirFunctionCall): ExpEmbedding? {
    val (range, element) = call.integerRangeTest(session) ?: return null
    val rangeCall = checkNotNull(call.explicitReceiver)
    executionAudit.consume(rangeCall)
    executionAudit.evaluate(rangeCall)
    fun isAboveLow(low: ExpEmbedding, x: ExpEmbedding) = compare(low, range.low.kind, x, element.kind, strict = false)
    fun isBelowHigh(x: ExpEmbedding, high: ExpEmbedding) = compare(x, element.kind, high, range.high.kind, strict = !range.inclusive)

    val low = operandOf(rangeCall, range.low.expression)
    val high = operandOf(rangeCall, range.high.expression)
    val x = operandOf(call, element.expression)
    val mayLeaveOutHigh = allowsOpaqueExpression && !high.value.isPure() && call.rangeTest(session)?.mayLeaveOutHigh == true
    if (!mayLeaveOutHigh) {
        return evaluateInOrder(listOf(low, high, x)).around { (lowValue, highValue, elementValue) ->
            And(isAboveLow(lowValue, elementValue), isBelowHigh(elementValue, highValue))
        }
    }
    val highValue = evaluateNext(high)
    return evaluateInOrder(listOf(low, x)).around { (lowValue, elementValue) ->
        val boolean = buildType { boolean() }
        val aboveLow = declareAnonVar(boolean, isAboveLow(lowValue, elementValue))
        val evaluatesHigh = declareAnonVar(boolean, unconstrainedValue(boolean))
        val upper = declareAnonVar(highValue.type, highValue)
        blockOf(
            aboveLow,
            evaluatesHigh,
            If(
                Or(aboveLow.variable, evaluatesHigh.variable),
                blockOf(upper, And(aboveLow.variable, isBelowHigh(elementValue, upper.variable))), BooleanLit(false), boolean,
            ),
        )
    }
}

/** The range literal and the element of this call when [convertRangeMembership] converts it. */
private fun FirFunctionCall.integerRangeTest(session: FirSession): Pair<RangeLiteral, Operand>? {
    val id = toResolvedCallableSymbol()?.callableId ?: return null
    if (id.callableName.asString() != "contains" || id.packageName != rangesPackage || arguments.size != 1) return null
    val range = explicitReceiver?.rangeLiteral(session) ?: return null
    return argument.operand()?.takeIf { (it.kind == null) == (range.low.kind == null) }?.let { range to it }
}

/** Whether [convertRangeMembership] converts [call], a call of [symbol]. */
internal fun ProgramConversionContext.convertsRangeMembership(call: FirFunctionCall, symbol: FirFunctionSymbol<*>): Boolean =
    !symbol.hasUserModel(session) && call.integerRangeTest(session) != null

/** How a coercion function compares two of its operands with `<`, and its result [type]. */
private class Coercion(private val type: TypeEmbedding, val less: (ExpEmbedding, ExpEmbedding) -> ExpEmbedding) {
    fun atLeast(value: ExpEmbedding, min: ExpEmbedding) = If(less(value, min), min, value, type)
    fun atMost(value: ExpEmbedding, max: ExpEmbedding) = If(less(max, value), max, value, type)
}

private fun integerCoercion(receiver: FirExpression, bounds: List<FirExpression>): Coercion? {
    val kind = receiver.integerKind() ?: return null
    if (bounds.any { it.integerKind() != kind }) return null
    return Coercion(buildType { existing(kind.pretype) }) { a, b -> compare(a, kind, b, kind, strict = true) }
}

private fun StmtConversionContext.floatingCoercion(symbol: FirFunctionSymbol<*>): Coercion? {
    val declared = symbol.resolvedReceiverType ?: return null
    val less = floatingLess(declared) ?: return null
    return Coercion(embedType(declared), less)
}

private fun literalsInOrder(min: FirExpression, max: FirExpression): Boolean {
    fun FirExpression.value(): Any? = floatingLiteralValue() ?: (this as? FirLiteralExpression)?.value
    val low = min.value()
    val high = max.value()
    return low is Long && high is Long && low <= high || low is Double && high is Double && low <= high ||
            low is Float && high is Float && low <= high
}

/**
 * Converts `coerceAtLeast`, `coerceAtMost` and the two-bound `coerceIn` on `Int`, `Long`, `Double` and `Float` to their
 * definitions. `coerceIn` throws when the minimum exceeds the maximum.
 */
fun StmtConversionContext.convertCoercion(call: FirFunctionCall): ExpEmbedding? {
    val symbol = call.calleeReference.toResolvedFunctionSymbol() ?: return null
    val id = symbol.callableId
    if (id.packageName != rangesPackage || id.classId != null) return null
    val receiver = call.explicitReceiver ?: return null
    val bounds = call.parameterArguments(symbol)
    val coercion = integerCoercion(receiver, bounds.map { (_, bound) -> bound }) ?: floatingCoercion(symbol) ?: return null
    val operands = listOf(receiver) + bounds.map { (_, bound) -> bound }
    fun evaluated(body: (List<ExpEmbedding>) -> ExpEmbedding) = evaluateInOrder(operands.map { operandOf(call, it) }).around(body)
    return when (id.callableName.asString()) {
        "coerceAtLeast" -> if (bounds.size != 1) null else evaluated { (value, min) -> coercion.atLeast(value, min) }
        "coerceAtMost" -> if (bounds.size != 1) null else evaluated { (value, max) -> coercion.atMost(value, max) }
        "coerceIn" -> {
            if (bounds.size != 2) return null
            val minimumFirst = bounds.first().first == symbol.valueParameterSymbols.first()
            val (firstBound, secondBound) = bounds
            val (minBound, maxBound) = boundOrder(firstBound.second, secondBound.second, minimumFirst)
            evaluated { (value, first, second) ->
                val (min, max) = boundOrder(first, second, minimumFirst)
                val clamped = coercion.atMost(coercion.atLeast(value, min), max)
                if (literalsInOrder(minBound, maxBound)) clamped
                else Block {
                    add(If(coercion.less(max, min), exceptionalExit(KotlinCondition.ExceptionSource.THROW, throwEffect), UnitLit, buildType { unit() }))
                    add(clamped)
                }
            }
        }
        else -> null
    }?.also { trust.recordCoercion(symbol) }
}

private fun <T> boundOrder(first: T, second: T, minimumFirst: Boolean): Pair<T, T> =
    if (minimumFirst) first to second else second to first
