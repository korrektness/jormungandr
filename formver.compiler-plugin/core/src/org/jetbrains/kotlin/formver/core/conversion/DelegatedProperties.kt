/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.KtFakeSourceElementKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.containingClassLookupTag
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.expressions.FirCallableReferenceAccess
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirReturnExpression
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.expressions.FirVariableAssignment
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirDelegateFieldSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertyAccessorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.unwrapSubstitutionOverrides
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.embeddings.callables.insertCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.PropertyAccessEmbedding
import org.jetbrains.kotlin.formver.core.functionCallArguments
import org.jetbrains.kotlin.formver.core.isBorrowed
import org.jetbrains.kotlin.formver.core.isUnique

/** Whether a lexical `val` stores a shared parameter directly as its delegate, without `provideDelegate`. */
context(checker: CheckerContext)
internal fun FirPropertySymbol.hasSharedDelegateCapture(): Boolean {
    if (!isLexicalLocal || !isVal) return false
    val reference = delegate as? FirPropertyAccessExpression ?: return false
    val parameter = reference.calleeReference.symbol as? FirValueParameterSymbol ?: return false
    return !parameter.isUnique() && !parameter.isBorrowed()
}

/**
 * The delegate of a delegated property. A local delegate is the local variable [declareLocalDelegate] declares. Any
 * other delegate is set during construction, which SnaKt does not convert, so a read gives an arbitrary value of its
 * type after evaluating the receiver.
 */
internal fun StmtConversionContext.delegateAccess(
    access: FirPropertyAccessExpression,
    symbol: FirDelegateFieldSymbol,
): PropertyAccessEmbedding {
    if (symbol.correspondingPropertySymbol.isLexicalLocal) return capturedAccess(symbol) ?: resolveLocal(symbol)
    val receiver = evaluateOperands(listOfNotNull(access.dispatchReceiver?.let { operand(it, null) }))
    return object : PropertyAccessEmbedding {
        override fun getValue(ctx: StmtConversionContext): ExpEmbedding =
            receiver.around { ctx.readUnmodelled(ctx.embedType(access), it.singleOrNull(), symbol.accessEffect(ctx.session)) }

        override fun setValue(value: ExpEmbedding, ctx: StmtConversionContext): ExpEmbedding =
            throw UnsupportedFeatureException(access.source, "a write to the delegate of a delegated property")
    }
}

/** Declares the local variable holding the delegate of the local delegated property [symbol]. */
internal fun StmtConversionContext.declareLocalDelegate(symbol: FirPropertySymbol): ExpEmbedding =
    declareLocalVariable(symbol.delegateFieldSymbol!!, convert(symbol.delegate!!), embedType(symbol.delegate!!))

/**
 * A read of [access] or a write by [assignment] calls `getValue` or `setValue` directly for a local or final delegated
 * property with at most one receiver and no context parameters. Other accesses return null for ordinary conversion.
 * The property receiver and assigned value are evaluated in source order. The generated call takes them as its own
 * parameters declare, not as the property accessor declares. An enclosing dispatch receiver has an arbitrary value.
 */
internal fun StmtConversionContext.callDelegate(
    access: FirPropertyAccessExpression, assignment: FirVariableAssignment? = null,
): ExpEmbedding? {
    val symbol = access.calleeReference.symbol as? FirPropertySymbol ?: return null
    if (!symbol.hasDelegate || symbol.needsAccessorArguments) return null
    if (!symbol.isLexicalLocal && !symbol.isFinal) return null
    val accessor = if (assignment == null) symbol.getterSymbol else symbol.setterSymbol
    val call = delegateCall(accessor)
    val parameter = accessor?.valueParameterSymbols?.singleOrNull()
    val callee = call.toResolvedCallableSymbol() as? FirFunctionSymbol<*>
        ?: throw SnaktInternalException(call.source, "A delegated property accessor calls no function.")
    val receiver = access.writtenReceivers().singleOrNull()?.let { operandOf(access, it).copy(site = assignment ?: access) }
    val value = assignment?.let { operand(it.rValue, access.resolvedType) }
    val evaluated = evaluateInOrder(listOfNotNull(receiver, value))
    requireLawfulTypeArguments(call, callee)
    call.dispatchReceiver?.let { registerLawfulClassArguments(it.resolvedType) }
    val embedding = embedAnyFunction(callee)
    reportOpaqueLibraryCall(call, callee, embedding)
    return evaluated.around { values ->
        val thisRef = values.firstOrNull().takeIf { receiver != null }
        val written = values.lastOrNull().takeIf { value != null }
        val args = delegateArguments(access, call, symbol, parameter, thisRef, written)
        withCallSite(call) { embedding.insertCall(args, this, embedType(call.resolvedType)) }
    }
}

private fun StmtConversionContext.delegateArguments(
    access: FirPropertyAccessExpression, call: FirFunctionCall, symbol: FirPropertySymbol, parameter: FirValueParameterSymbol?,
    thisRef: ExpEmbedding?, written: ExpEmbedding?,
): List<ExpEmbedding> =
    call.functionCallArguments.map { argument ->
        val argumentSymbol = (argument as? FirPropertyAccessExpression)?.calleeReference?.symbol
        when {
            argument is FirThisReceiverExpression && symbol.isLexicalLocal -> throw UnsupportedFeatureException(
                access.source, "a local delegated property whose accessor is a member of an enclosing class"
            )
            argument is FirThisReceiverExpression && !isReceiverOf(argument, symbol) -> unconstrainedValue(embedType(argument))
            argument is FirThisReceiverExpression -> thisRef ?: throw SnaktInternalException(
                argument.source, "A delegated property accessor reads a receiver its access does not have."
            )
            argumentSymbol == parameter && written != null -> written
            argumentSymbol is FirDelegateFieldSymbol && !symbol.isLexicalLocal -> unconstrainedValue(embedType(argument))
            else -> convert(argument)
        }
    }

/** Whether [receiver], in the accessor of [property], is the receiver of the property rather than an object of another class around it. */
private fun isReceiverOf(receiver: FirThisReceiverExpression, property: FirPropertySymbol): Boolean {
    val bound = receiver.calleeReference.boundSymbol as? FirClassSymbol<*> ?: return true
    return bound.toLookupTag() == property.unwrapSubstitutionOverrides().unwrapFakeOverrides().containingClassLookupTag()
}

@OptIn(SymbolInternals::class)
private fun delegateCall(accessor: FirPropertyAccessorSymbol?): FirFunctionCall {
    val statement = accessor?.fir?.body?.statements?.singleOrNull()
    val call = (statement as? FirReturnExpression)?.result ?: statement
    return call as? FirFunctionCall
        ?: throw SnaktInternalException(accessor?.source, "A delegated property accessor does not call its delegate.")
}

/**
 * An arbitrary value of the type of [reference] when it is the property reference a delegated property accessor passes
 * to `getValue` or `setValue`, else null.
 */
internal fun StmtConversionContext.delegateAccessorReference(reference: FirCallableReferenceAccess): ExpEmbedding? =
    if (reference.source?.kind is KtFakeSourceElementKind.DelegatedPropertyAccessor) {
        unconstrainedValue(embedType(reference.resolvedType))
    } else null
