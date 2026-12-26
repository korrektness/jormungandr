/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.declarations.utils.isLateInit
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirLiteralExpression
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirSmartCastExpression
import org.jetbrains.kotlin.fir.expressions.FirStringConcatenationCall
import org.jetbrains.kotlin.fir.expressions.FirSuperReceiverExpression
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.blockOf
import org.jetbrains.kotlin.formver.locality.plugin.implicitToStringMayRunProgramCode
import org.jetbrains.kotlin.formver.locality.plugin.printsAsImmutableValue
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.StandardClassIds
import org.jetbrains.kotlin.util.OperatorNameConventions

/**
 * The most parts for which the backend is known to evaluate every part before the first `toString`. The JVM bounds the
 * arguments of one concatenation, so a longer chain is split.
 */
private const val MAX_REORDERED_PARTS = 100

/** A part of a concatenation; [explicitToString] is a part whose `toString` call the source writes. */
private data class ConcatenationPart(val expression: FirExpression, val explicitToString: Boolean = false)

/**
 * The parts of the concatenation [this] as the backend flattens it, through nested templates, `String.plus` calls and
 * `toString` calls, or `null` when [this] is not a concatenation.
 */
private fun FirExpression.concatenationParts(): List<ConcatenationPart>? = when (this) {
    is FirSmartCastExpression -> originalExpression.concatenationParts()
    is FirStringConcatenationCall -> arguments.flatMap { it.partsWithin() }
    is FirFunctionCall -> {
        val id = (toResolvedCallableSymbol() as? FirNamedFunctionSymbol)?.callableId
        val receiver = dispatchReceiver ?: extensionReceiver
        val isStringPlus = id?.packageName == FqName("kotlin") && id.callableName == OperatorNameConventions.PLUS &&
                (id.classId == StandardClassIds.String ||
                        id.className == null && extensionReceiver?.resolvedType?.classId == StandardClassIds.String)
        if (isStringPlus && receiver != null) receiver.partsWithin() + arguments.single().partsWithin() else null
    }
    else -> null
}

private fun FirExpression.partsWithin(): List<ConcatenationPart> {
    concatenationParts()?.let { return it }
    val receiver = toStringReceiver() ?: return listOf(ConcatenationPart(this))
    return receiver.concatenationParts() ?: listOf(ConcatenationPart(receiver, explicitToString = true))
}

/** Converts an explicit `toString()` that resolves to the member of `String` to its receiver, which is what the call returns. */
internal fun StmtConversionContext.convertStringToString(call: FirFunctionCall): ExpEmbedding? {
    if (call.toResolvedCallableSymbol()?.callableId != stringToStringId) return null
    val receiver = call.dispatchReceiver ?: return null
    return evaluateOperands(listOf(operandOf(call, receiver))).around { (value) -> value }
}

private val stringToStringId = CallableId(StandardClassIds.String, OperatorNameConventions.TO_STRING)

/** The receiver of [this] when it is a `toString` call that the backend replaces by printing the receiver. */
private fun FirExpression.toStringReceiver(): FirExpression? {
    if (this is FirSmartCastExpression) return originalExpression.toStringReceiver()
    val call = this as? FirFunctionCall ?: return null
    val id = (call.toResolvedCallableSymbol() as? FirNamedFunctionSymbol)?.callableId ?: return null
    if (id.callableName != OperatorNameConventions.TO_STRING || call.arguments.isNotEmpty()) return null
    val extension = call.extensionReceiver
    val receiver = if (id.className == null) extension.takeIf { id.packageName == FqName("kotlin") }
    else call.dispatchReceiver.takeIf { extension == null }
    return receiver?.takeUnless { it is FirSuperReceiverExpression }
}

/** Whether evaluating [this] neither runs code nor reads a value that code can change behind the caller. */
private fun StmtConversionContext.isUnaffectedByToString(expression: FirExpression): Boolean = when (expression) {
    is FirLiteralExpression, is FirThisReceiverExpression -> true
    is FirSmartCastExpression -> isUnaffectedByToString(expression.originalExpression)
    is FirPropertyAccessExpression -> when (val symbol = expression.toResolvedCallableSymbol()) {
        is FirValueParameterSymbol -> true
        is FirPropertySymbol -> !symbol.isLateInit && !symbol.hasDelegate &&
                (symbol.isLocal || !symbol.isVar && isGuaranteedDefaultProperty(symbol) &&
                        expression.dispatchReceiver?.let(::isUnaffectedByToString) != false)
        else -> false
    }
    else -> false
}

/**
 * [result], the value of [concatenation], after what a backend that calls every `toString` only once all parts are
 * evaluated may still do. Another backend calls each one before the next part, where the `String.plus` of that part
 * models it, so what either may change is forgotten both there and here. An explicit `toString` is modelled where it is
 * written, which holds under one order only, so it is unsupported where the orders differ. Neither a specification nor a
 * `@Pure` function writes, so there [result] stays as it is.
 */
fun StmtConversionContext.withDeferredToString(concatenation: FirExpression, result: ExpEmbedding): ExpEmbedding {
    if (!allowsOpaqueExpression) return result
    val parts = concatenation.concatenationParts() ?: return result
    var deferred = false
    parts.forEachIndexed { index, (expression, explicitToString) ->
        if (parts.drop(index + 1).all { isUnaffectedByToString(it.expression) }) return@forEachIndexed
        val type = expression.resolvedType
        context(checkerContext) {
            if (explicitToString && !printsAsImmutableValue(type)) throw UnsupportedFeatureException(
                expression.source, "`toString()` in a concatenation before a part whose value or effect may depend on it",
            )
            if (implicitToStringMayRunProgramCode(type)) deferred = true
        }
    }
    if (!deferred) return result
    if (parts.size > MAX_REORDERED_PARTS) throw UnsupportedFeatureException(
        concatenation.source, "concatenation of ${parts.size} parts that calls a `toString` of the program",
    )
    val value = declareAnonVar(result.type, result)
    return blockOf(value, runImplicitCall(), value.variable)
}
