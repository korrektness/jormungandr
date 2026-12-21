/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.expressions.FirComparisonExpression
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirLiteralExpression
import org.jetbrains.kotlin.fir.expressions.FirSmartCastExpression
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.resolve.symbol
import org.jetbrains.kotlin.formver.core.functionCallArguments
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.types.*
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.purity.isPure
import org.jetbrains.kotlin.name.StandardClassIds
import org.jetbrains.kotlin.utils.addIfNotNull
import org.jetbrains.kotlin.types.ConstantValueKind

private val floatingClassIds = setOf(StandardClassIds.Double, StandardClassIds.Float)
private val integerClassIds =
    setOf(StandardClassIds.Byte, StandardClassIds.Short, StandardClassIds.Int, StandardClassIds.Long)

private val floatingMembers = setOf(
    "plus", "minus", "times", "div", "rem", "unaryMinus", "unaryPlus", "inc", "dec", "compareTo", "equals",
    "toByte", "toShort", "toInt", "toLong", "toFloat", "toDouble", "toChar",
)
private val floatingTests = setOf("isNaN", "isInfinite", "isFinite")

/** Whether every value of this type is a `Double`, or every value is a `Float`, or is null. */
internal fun ConeKotlinType.isFloating(): Boolean = when (this) {
    is ConeFlexibleType -> lowerBound.isFloating()
    is ConeDefinitelyNotNullType -> original.isFloating()
    is ConeTypeParameterType -> lookupTag.symbol.resolvedBounds.any { it.coneType.isFloating() }
    is ConeIntersectionType -> intersectedTypes.any { it.isFloating() }
    else -> classId in floatingClassIds
}

private fun FirExpression.comparisonKey(session: FirSession): String {
    val type = resolvedType.withNullability(false, session.typeContext).renderReadable()
    if (this !is FirSmartCastExpression) return type
    val original = originalExpression.comparisonKey(session)
    return if (originalExpression.resolvedType.isFloating()) original else "$original as $type"
}

private fun FirFunctionSymbol<*>.isFloatingOperation(): Boolean {
    val id = callableId ?: return false
    if (id.packageName != StandardClassIds.BASE_KOTLIN_PACKAGE) return false
    val name = id.callableName.asString()
    val owner = id.classId
    val operandTypes = valueParameterSymbols.map { it.resolvedReturnType }
    return when {
        owner == null -> name in floatingTests && receiverParameterSymbol?.resolvedType?.isFloating() == true
        owner in floatingClassIds -> name in floatingMembers
        owner in integerClassIds -> name in floatingMembers && name != "equals" &&
                (operandTypes + resolvedReturnType).any { it.isFloating() }
        else -> false
    }
}

private fun StmtConversionContext.evaluateInOrder(operands: List<CallOperand>): EvaluatedOperands {
    if (operands.all { it.value.isPure() }) return evaluateOperands(operands)
    val declarations = mutableListOf<Declare>()
    val values = operands.map { operand ->
        val (declaration, usage) =
            argumentDeclaration(operand.value, operand.value.type, snapshotMutableReference = true)
        declarations.addIfNotNull(declaration)
        operand.deferredCheck?.let { checkedCast(usage, embedType(it)) } ?: usage
    }
    return EvaluatedOperands(declarations, values)
}

/**
 * Converts arithmetic, `compareTo`, numeric conversions and classification of `Double` and `Float` to uninterpreted
 * functions, and their `equals` to the `==` relation of the boxed values.
 */
internal fun StmtConversionContext.convertFloatingCall(call: FirFunctionCall, symbol: FirFunctionSymbol<*>): ExpEmbedding? {
    if (!symbol.isFloatingOperation()) return null
    val operands = call.functionCallArguments.map { operandOf(call, it) }
    val returnType = embedType(call.resolvedType)
    val operation = "${symbol.name.asString()} ${symbol.callableId}" +
            symbol.valueParameterSymbols.joinToString { it.resolvedReturnType.renderReadable() }
    return evaluateInOrder(operands).around { args ->
        if (symbol.name.asString() == "equals") boxedFloatingEquality(symbol.dispatchReceiverType!!, args[0], args[1])
        else FloatingOperation(operation, args, returnType)
    }
}

private fun StmtConversionContext.floatingOrdering(
    name: String, leftArg: FirExpression, rightArg: FirExpression, left: ExpEmbedding, right: ExpEmbedding,
): ExpEmbedding = FloatingOperation(
    "$name ${leftArg.comparisonKey(session)}, ${rightArg.comparisonKey(session)}", listOf(left, right), buildType { boolean() },
)

/** `a < b` and the other orderings of primitive floating values, or null for any other comparison. */
internal fun StmtConversionContext.convertFloatingComparison(comparison: FirComparisonExpression): ExpEmbedding? {
    val call = comparison.compareToCall
    val symbol = call.toResolvedCallableSymbol() as? FirFunctionSymbol<*> ?: return null
    if (!symbol.isFloatingOperation()) return null
    executionAudit.consume(call)
    val (leftArg, rightArg) = call.functionCallArguments
    val operands = call.functionCallArguments.map { operandOf(call, it) }
    return evaluateInOrder(operands).around { (left, right) ->
        floatingOrdering(comparison.operation.name, leftArg, rightArg, left, right)
    }
}

/** `==` on two operands of floating static type, which compares the primitive values as IEEE 754 does. */
internal fun StmtConversionContext.primitiveFloatingEquality(
    leftArg: FirExpression, rightArg: FirExpression, left: ExpEmbedding, right: ExpEmbedding,
): ExpEmbedding {
    fun compare(l: ExpEmbedding, r: ExpEmbedding) = floatingOrdering("eq", leftArg, rightArg, l, r)
    fun guarded(l: ExpEmbedding, r: ExpEmbedding) = SequentialOr(
        SequentialAnd(EqCmp(l, NullLit), EqCmp(r, NullLit)),
        SequentialAnd(
            SequentialAnd(NeCmp(l, NullLit), NeCmp(r, NullLit)),
            compare(l.withType(l.type.getNonNullable()), r.withType(r.type.getNonNullable())),
        ),
    )
    val nullable = listOf(leftArg, rightArg).any { it.resolvedType.canBeNull(session) }
    return evaluateInOrder(listOf(CallOperand(leftArg, left), CallOperand(rightArg, right))).around { (first, second) ->
        if (!nullable) compare(first, second)
        else {
            val leftVar = freshAnonVar(first.type)
            val rightVar = freshAnonVar(second.type)
            val executed = blockOf(Declare(leftVar, first), Declare(rightVar, second), guarded(leftVar, rightVar))
            ObjectEquality(first, second, executed, specified = guarded(first, second))
        }
    }
}

/** `a.equals(b)` on a `Double` or `Float` [left], which is deterministic and reflexive. */
internal fun StmtConversionContext.boxedFloatingEquality(
    owner: ConeKotlinType, left: ExpEmbedding, right: ExpEmbedding,
): ExpEmbedding {
    typeResolver.floatingTypes.add(embedType(owner))
    return EqualsRelation(left, right)
}

/** A `Double` or `Float` literal: literals with the same bits are one constant. */
internal fun StmtConversionContext.floatingLiteral(literal: FirLiteralExpression): ExpEmbedding? {
    val value = literal.value as? Number
    val bits = when (literal.kind) {
        ConstantValueKind.Double -> "Double ${value!!.toDouble().toRawBits()}"
        ConstantValueKind.Float -> "Float ${value!!.toFloat().toRawBits()}"
        else -> return null
    }
    return FloatingOperation("literal $bits", emptyList(), embedType(literal.resolvedType))
}
