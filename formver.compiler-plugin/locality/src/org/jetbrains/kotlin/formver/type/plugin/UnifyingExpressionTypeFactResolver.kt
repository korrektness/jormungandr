/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.type.plugin

import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.caches.FirCachesFactory
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.formver.facts.unwrapResolvedExpression
import org.jetbrains.kotlin.formver.facts.removeCast
import org.jetbrains.kotlin.formver.facts.collectTails

/**
 * Resolves the type fact of an expression by unifying the type facts of its tail subexpressions.
 *
 * @param TypeFact the type-fact class of the expression.
 * @param cachesFactory the factory for creating the cache for storing the subexpression results.
 * @param typeFactUnifier the type-fact unifier to use for unifying the type facts of the expression tails.
 * @param terminalTypeFactResolver the resolver for resolving the type fact of the expression if it has no tail
 *  subexpressions.
 */
class UnifyingExpressionTypeFactResolver<TypeFact>(
    cachesFactory: FirCachesFactory,
    private val typeFactUnifier: TypeFactUnifier<TypeFact>,
    private val terminalTypeFactResolver: ExpressionTypeFactResolver<TypeFact>
) : ExpressionTypeFactResolver<TypeFact> {
    private val cache = cachesFactory.createCache { expression: FirExpression, context: CheckerContext ->
        with(context) {
            extractTypeFactOf(expression)
        }
    }

    context(context: CheckerContext)
    override fun resolveTypeFactOf(expression: FirExpression): TypeFact =
        cache.getValue(expression, context)

    context(context: CheckerContext)
    private fun extractTypeFactOf(expression: FirExpression): TypeFact {
        val expression = expression.unwrapResolvedExpression().removeCast()
        val tails = expression.collectTails()

        if (!tails.any()) {
            return terminalTypeFactResolver.resolveTypeFactOf(expression)
        } else {
            return tails.map { resolveTypeFactOf(it) }.reduce(typeFactUnifier::join)
        }
    }
}
