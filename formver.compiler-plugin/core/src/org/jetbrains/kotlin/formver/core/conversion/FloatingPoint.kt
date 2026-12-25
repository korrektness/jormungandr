/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.common.hasUserModel
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.expressions.FirComparisonExpression
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirLiteralExpression
import org.jetbrains.kotlin.fir.expressions.FirOperation
import org.jetbrains.kotlin.fir.expressions.FirSmartCastExpression
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.resolve.symbol
import org.jetbrains.kotlin.formver.core.functionCallArguments
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.types.*
import org.jetbrains.kotlin.formver.core.domains.FloatingComparison
import org.jetbrains.kotlin.formver.core.domains.FloatingLiteralRank
import org.jetbrains.kotlin.formver.core.domains.FloatingNaNTest
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.purity.isPure
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.StandardClassIds
import org.jetbrains.kotlin.utils.addIfNotNull
import org.jetbrains.kotlin.types.ConstantValueKind
import org.jetbrains.kotlin.util.OperatorNameConventions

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

internal fun StmtConversionContext.evaluateInOrder(operands: List<CallOperand>): EvaluatedOperands {
    if (operands.all { it.value.isPure() }) return evaluateOperands(operands)
    operands.forEach { executionAudit.evaluate(it.expression) }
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
 * Converts arithmetic, `compareTo`, numeric conversions and classification of `Double` and `Float` to functions of which
 * only `isNaN` is interpreted, their `equals` to the `==` relation of the boxed values, and a negated literal to a literal.
 */
internal fun StmtConversionContext.convertFloatingCall(call: FirFunctionCall, symbol: FirFunctionSymbol<*>): ExpEmbedding? {
    if (!symbol.isFloatingOperation()) return null
    call.negatedFloatingLiteral()?.let { return floatingLiteral(it, call.resolvedType) }
    val isEquals = symbol.name.asString() == "equals"
    if (!isEquals) trust.recordFloatingOperation(symbol)
    val operands = call.functionCallArguments.map { operandOf(call, it) }
    val returnType = embedType(call.resolvedType)
    val operation = "${symbol.name.asString()} ${symbol.callableId}" +
            symbol.valueParameterSymbols.joinToString { it.resolvedReturnType.renderReadable() }
    return evaluateInOrder(operands).around { args ->
        if (isEquals) boxedFloatingEquality(symbol.dispatchReceiverType!!, args[0], args[1])
        else FloatingOperation(operation, args, returnType, FloatingNaNTest.takeIf { symbol.name.asString() == "isNaN" })
    }
}

/** `Double` or `Float` if this type is that class, or its nullable type. */
private fun ConeKotlinType.floatingClass(): ClassId? = (this as? ConeClassLikeType)?.classId?.takeIf { it in floatingClassIds }

/** The floating class that this expression has without a smart cast from a type that is not floating. */
private fun FirExpression.declaredFloatingClass(): ClassId? =
    if (this is FirSmartCastExpression) originalExpression.declaredFloatingClass() else resolvedType.floatingClass()

private fun StmtConversionContext.floatingOrdering(
    name: String, comparison: FloatingComparison,
    leftArg: FirExpression, rightArg: FirExpression, left: ExpEmbedding, right: ExpEmbedding,
): ExpEmbedding {
    val floatingClass = leftArg.declaredFloatingClass()
    val leftKey = leftArg.comparisonKey(session)
    val rightKey = rightArg.comparisonKey(session)
    trust.recordFloatingComparison(leftKey, rightKey)
    val interpreted = floatingClass != null && floatingClass == rightArg.declaredFloatingClass()
    return FloatingOperation(
        "$name $leftKey, $rightKey",
        listOf(left, right), buildType { boolean() }, comparison.takeIf { interpreted },
    )
}

private val floatingOrderings = mapOf(
    FirOperation.LT to FloatingComparison.LT, FirOperation.LT_EQ to FloatingComparison.LT_EQ,
    FirOperation.GT to FloatingComparison.GT, FirOperation.GT_EQ to FloatingComparison.GT_EQ,
)

/**
 * The values that `kotlin.ranges` functions such as `Double.coerceAtMost` compare with `<`: [type] is the declared receiver
 * type of the function. Null if it is neither `Double` nor `Float`, as in the generic functions, which use `compareTo`.
 */
internal fun StmtConversionContext.floatingLess(type: ConeKotlinType): ((ExpEmbedding, ExpEmbedding) -> ExpEmbedding)? {
    if (type.floatingClass() == null) return null
    val key = type.renderReadable()
    return { a, b ->
        trust.recordFloatingComparison(key, key)
        FloatingOperation("LT $key, $key", listOf(a, b), buildType { boolean() }, FloatingComparison.LT)
    }
}

/** `a < b` and the other orderings of primitive floating values, or null for any other comparison. */
internal fun StmtConversionContext.convertFloatingComparison(comparison: FirComparisonExpression): ExpEmbedding? {
    val call = comparison.compareToCall
    val symbol = call.toResolvedCallableSymbol() as? FirFunctionSymbol<*> ?: return null
    if (!symbol.isFloatingOperation() || symbol.hasUserModel(session)) return null
    executionAudit.consume(call)
    val (leftArg, rightArg) = call.functionCallArguments
    val operands = call.functionCallArguments.map { operandOf(call, it) }
    return evaluateInOrder(operands).around { (left, right) ->
        floatingOrdering(comparison.operation.name, floatingOrderings.getValue(comparison.operation), leftArg, rightArg, left, right)
    }
}

/** `==` on two operands of floating static type, which compares the primitive values as IEEE 754 does. */
internal fun StmtConversionContext.primitiveFloatingEquality(
    leftArg: FirExpression, rightArg: FirExpression, left: ExpEmbedding, right: ExpEmbedding,
): ExpEmbedding {
    fun compare(l: ExpEmbedding, r: ExpEmbedding) = floatingOrdering("eq", FloatingComparison.EQ, leftArg, rightArg, l, r)
    fun guarded(l: ExpEmbedding, r: ExpEmbedding) = SequentialOr(
        SequentialAnd(EqCmp(l, NullLit), EqCmp(r, NullLit)),
        SequentialAnd(
            SequentialAnd(NeCmp(l, NullLit), NeCmp(r, NullLit)),
            compare(l.withType(l.type.getNonNullable()), r.withType(r.type.getNonNullable())),
        ),
    )
    val nullable = listOf(leftArg, rightArg).any { it.resolvedType.canBeNull(session) }
    return evaluateInOrder(listOf(CallOperand(null, left), CallOperand(null, right))).around { (first, second) ->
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
    typeResolver.floatingTypes[embedType(owner)] = checkNotNull(owner.classId)
    return EqualsRelation(left, right)
}

private fun FirLiteralExpression.floatingValue(): Number? = when (kind) {
    ConstantValueKind.Double -> (value as Number).toDouble()
    ConstantValueKind.Float -> (value as Number).toFloat()
    else -> null
}

private fun FirFunctionCall.negatedFloatingLiteral(): Number? {
    val literal = explicitReceiver as? FirLiteralExpression ?: return null
    if (toResolvedCallableSymbol()?.name != OperatorNameConventions.UNARY_MINUS) return null
    return when (val value = literal.floatingValue()) {
        is Double -> -value
        is Float -> -value
        else -> null
    }
}

/** The value of a `Double` or `Float` literal or of a negated one, or null for any other expression. */
internal fun FirExpression.floatingLiteralValue(): Number? = when (this) {
    is FirLiteralExpression -> floatingValue()
    is FirFunctionCall -> negatedFloatingLiteral()
    else -> null
}

/** A `Double` or `Float` literal: literals with the same bits are one constant. */
internal fun StmtConversionContext.floatingLiteral(literal: FirLiteralExpression): ExpEmbedding? =
    literal.floatingValue()?.let { floatingLiteral(it, literal.resolvedType) }

private fun StmtConversionContext.floatingLiteral(value: Number, type: ConeKotlinType): ExpEmbedding {
    val bits = if (value is Float) "Float ${value.toRawBits()}" else "Double ${value.toDouble().toRawBits()}"
    return FloatingOperation("literal $bits", emptyList(), embedType(type), FloatingLiteralRank.of(value))
}
