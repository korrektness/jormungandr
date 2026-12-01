/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.declarations.FirAnonymousFunction
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.expressions.FirSuperReceiverExpression
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.resolve.defaultType
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirReceiverParameterSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException

internal enum class ReceiverReadPolicy { Enclosing, SpecifiedLambda }

private class ReceiverReadCollector(private val policy: ReceiverReadPolicy) : FirVisitorVoid() {
    private val declared = mutableSetOf<FirBasedSymbol<*>>()
    private val reads = linkedMapOf<FirBasedSymbol<*>, FirThisReceiverExpression>()

    override fun visitElement(element: FirElement) {
        when (element) {
            is FirDeclaration -> if (policy == ReceiverReadPolicy.Enclosing || element is FirAnonymousFunction) {
                declared.add(element.symbol)
            }
            is FirThisReceiverExpression -> when (val symbol = element.calleeReference.boundSymbol) {
                is FirReceiverParameterSymbol -> reads.putIfAbsent(symbol, element)
                is FirClassSymbol<*> -> if (policy == ReceiverReadPolicy.SpecifiedLambda || symbol.classKind != ClassKind.OBJECT) {
                    reads.putIfAbsent(symbol, element)
                }
                else -> Unit
            }
            is FirSuperReceiverExpression -> if (policy == ReceiverReadPolicy.SpecifiedLambda) {
                throw UnsupportedFeatureException(element.source, "`super` in a lambda that is not inlined")
            }
        }
        element.acceptChildren(this)
    }

    fun captures() = reads.filterKeys { symbol ->
        val owner = (symbol as? FirReceiverParameterSymbol)?.containingDeclarationSymbol ?: symbol
        owner !in declared
    }
}

/** The first `this` expression for each captured symbol, in traversal order. Specified lambdas include object and
 * class receivers and exclude only receiver parameters introduced by the lambda or its nested lambdas. */
internal fun FirElement.receiverReads(policy: ReceiverReadPolicy): Map<FirBasedSymbol<*>, FirThisReceiverExpression> {
    val collector = ReceiverReadCollector(policy)
    accept(collector)
    return collector.captures()
}

internal fun FirBasedSymbol<*>.declaredReceiverType(): ConeKotlinType = when (this) {
    is FirReceiverParameterSymbol -> resolvedType
    is FirClassSymbol<*> -> defaultType()
    else -> error("Unexpected receiver: $this")
}
