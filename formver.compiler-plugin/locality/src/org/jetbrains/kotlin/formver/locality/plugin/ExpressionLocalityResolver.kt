/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.locality.plugin

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.caches.firCachesFactory
import org.jetbrains.kotlin.fir.expressions.FirAnonymousFunctionExpression
import org.jetbrains.kotlin.fir.expressions.FirCall
import org.jetbrains.kotlin.fir.expressions.FirCallableReferenceAccess
import org.jetbrains.kotlin.fir.expressions.FirCheckedSafeCallSubject
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirReturnExpression
import org.jetbrains.kotlin.fir.expressions.FirSafeCallExpression
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.expressions.FirThrowExpression
import org.jetbrains.kotlin.fir.extensions.FirExtensionSessionComponent
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.ControlFlowGraph
import org.jetbrains.kotlin.fir.resolve.dfa.controlFlowGraph
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirReceiverParameterSymbol
import org.jetbrains.kotlin.formver.facts.implicitlyKeptOperands
import org.jetbrains.kotlin.formver.facts.whenSubjectInitializer
import org.jetbrains.kotlin.formver.intrinsics.plugin.aliasedArrayCopyDestination
import org.jetbrains.kotlin.formver.intrinsics.plugin.aliasedStringBuilderReceiver
import org.jetbrains.kotlin.formver.locality.contract.plugin.resolveLocalityContract
import org.jetbrains.kotlin.formver.readonly.plugin.isInSpecification
import org.jetbrains.kotlin.formver.type.plugin.CallArgumentTypeFactsMapper
import org.jetbrains.kotlin.formver.type.plugin.ExpressionTypeFactResolver
import org.jetbrains.kotlin.formver.type.plugin.ImplicitArgumentTypeFactsResolver
import org.jetbrains.kotlin.formver.type.plugin.InvokeParameterTypeFactsResolver
import org.jetbrains.kotlin.formver.type.plugin.QualifiedAccessArgumentTypeFactMapper
import org.jetbrains.kotlin.formver.type.plugin.ReturnResultTypeFactResolver
import org.jetbrains.kotlin.formver.type.plugin.ThrowExceptionTypeFactResolver
import org.jetbrains.kotlin.formver.type.plugin.UnifyingExpressionTypeFactResolver
import org.jetbrains.kotlin.formver.type.plugin.checkedReceiver

private object TerminalLocalityResolver : ExpressionTypeFactResolver<Locality> {
    context(context: CheckerContext)
    override fun resolveTypeFactOf(expression: FirExpression): Locality {
        (expression.aliasedArrayCopyDestination(context.session) ?: expression.aliasedStringBuilderReceiver(context.session))?.let { return it.resolveLocality() }
        return when (expression) {
            is FirAnonymousFunctionExpression -> {
                val graph = expression.anonymousFunction.controlFlowGraphReference?.controlFlowGraph
                    ?: return Locality.Global

                // Called-in-place lambdas keep their captures in the enclosing flow.
                if (graph.kind == ControlFlowGraph.Kind.AnonymousFunctionCalledInPlace) Locality.Global
                else graph.resolveScopeLocality()
            }

            is FirCheckedSafeCallSubject -> expression.checkedReceiver?.resolveLocality() ?: Locality.Global

            is FirSafeCallExpression -> (expression.selector as? FirExpression)?.resolveLocality() ?: Locality.Global

            is FirCallableReferenceAccess -> {
                // A bound reference retains its receiver as well as the callable's lexical captures.
                val callableLocality = (expression.calleeReference.symbol as? FirCallableSymbol<*>)
                    ?.resolveLocality() ?: Locality.Global
                listOfNotNull(expression.dispatchReceiver, expression.extensionReceiver)
                    .fold(callableLocality) { locality, receiver -> locality.join(receiver.resolveLocality()) }
            }

            is FirQualifiedAccessExpression ->
                when (expression) {
                    is FirPropertyAccessExpression, is FirThisReceiverExpression ->
                        when (val symbol = expression.calleeReference.symbol) {
                            is FirCallableSymbol<*> -> symbol.whenSubjectInitializer
                                ?.let { symbol.resolveLocality().join(it.resolveLocality()) } ?: symbol.resolveLocality()
                            is FirReceiverParameterSymbol -> symbol.resolveLocality()
                            is FirClassSymbol<*> -> symbol.resolveReceiverLocality()
                            else -> Locality.Global
                        }
                    else -> Locality.Global
                }

            else -> Locality.Global
        }
    }
}

internal class ExpressionLocalityResolver(session: FirSession) :
    ExpressionTypeFactResolver<Locality> by UnifyingExpressionTypeFactResolver(
        session.firCachesFactory,
        LocalityUnifier,
        TerminalLocalityResolver
    ), FirExtensionSessionComponent(session) {
    companion object : ExpressionTypeFactResolver<Locality> {
        fun getFactory(): Factory {
            return Factory { session -> ExpressionLocalityResolver(session) }
        }

        context(context: CheckerContext)
        override fun resolveTypeFactOf(expression: FirExpression): Locality =
            context.session.expressionLocalityResolver.resolveTypeFactOf(expression)
    }
}

private val FirSession.expressionLocalityResolver: ExpressionLocalityResolver
    by FirSession.sessionComponentAccessor()

context(context: CheckerContext)
fun FirExpression.resolveLocality(): Locality =
    ExpressionLocalityResolver.resolveTypeFactOf(this)

/**
 * A return inside a specification yields its value to the enclosing specification expression, which stores nothing,
 * so it may return a local value.
 */
internal object ReturnResultLocalityResolver : ReturnResultTypeFactResolver<Locality> {
    context(context: CheckerContext)
    override fun resolveResultTypeFactOf(expression: FirReturnExpression): Locality =
        if (context.isInSpecification()) Locality.Local else Locality.Global
}

internal object ThrowExceptionLocalityResolver : ThrowExceptionTypeFactResolver<Locality> {
    context(context: CheckerContext)
    override fun resolveExceptionTypeFactOf(expression: FirThrowExpression): Locality = Locality.Global
}

private object InvokeParametersLocalityResolver : InvokeParameterTypeFactsResolver<Locality> {
    context(context: CheckerContext)
    override fun resolveInvokeParametersOf(receiver: FirExpression): List<Locality>? =
        receiver.resolveLocalityContract()?.parameterTypeFacts?.map { it.typeFact }
}

/** An implicit call in a specification is never run, so it keeps nothing. */
private object ImplicitCallLocalityResolver : ImplicitArgumentTypeFactsResolver<Locality> {
    context(context: CheckerContext)
    override fun resolveImplicitArgumentsOf(call: FirCall): List<Pair<FirExpression, Locality>> =
        if (context.isInSpecification()) emptyList()
        else call.implicitlyKeptOperands().map { it to Locality.Global }
}

val CallArgumentLocalitiesMapper = CallArgumentTypeFactsMapper(
    CallParameterLocalityResolver,
    InvokeParametersLocalityResolver,
    ImplicitCallLocalityResolver,
)

val QualifiedAccessArgumentLocalitiesMapper = QualifiedAccessArgumentTypeFactMapper(
    ReceiverLocalityResolver,
    VariableLocalityResolver,
    DispatchReceiverLocalityResolver,
)
