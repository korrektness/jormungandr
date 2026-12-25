/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirAnonymousInitializer
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.expressions.FirArgumentList
import org.jetbrains.kotlin.fir.expressions.FirBlock
import org.jetbrains.kotlin.fir.expressions.FirBooleanOperatorExpression
import org.jetbrains.kotlin.fir.expressions.FirComparisonExpression
import org.jetbrains.kotlin.fir.expressions.FirDelegatedConstructorCall
import org.jetbrains.kotlin.fir.expressions.FirEqualityOperatorCall
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirLiteralExpression
import org.jetbrains.kotlin.fir.expressions.FirOperation
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.expressions.FirVariableAssignment
import org.jetbrains.kotlin.fir.expressions.FirWhenBranch
import org.jetbrains.kotlin.fir.expressions.FirWhenExpression
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.references.FirReference
import org.jetbrains.kotlin.fir.references.toResolvedConstructorSymbol
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.types.FirTypeRef
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.common.isLibraryDeclaration
import org.jetbrains.kotlin.formver.core.isFormverFunctionNamed
import org.jetbrains.kotlin.formver.core.isPure
import org.jetbrains.kotlin.formver.uniqueness.plugin.constructsAlwaysShared
import org.jetbrains.kotlin.formver.uniqueness.plugin.isAlwaysShared
import org.jetbrains.kotlin.formver.uniqueness.plugin.isOwnerToken

/**
 * Whether a call of [this] constructor keeps the shared state of a program with owner marks: it creates a token or an object
 * that is always shared, and construction only computes values and stores them in the new object. It does not hold when
 * construction of the class may construct the class again.
 */
internal fun FirConstructorSymbol.keepsSharedState(session: FirSession): Boolean = keepsSharedState(session, emptySet())

private fun FirConstructorSymbol.keepsSharedState(session: FirSession, inProgress: Set<FirRegularClassSymbol>): Boolean {
    val owner = resolvedReturnType.toRegularClassSymbol(session) ?: return false
    if (owner in inProgress) return false
    return (owner.isOwnerToken(session) || owner.isAlwaysShared(session)) && owner.constructsQuietly(session, inProgress + owner)
}

@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
private fun FirRegularClassSymbol.constructsQuietly(session: FirSession, inProgress: Set<FirRegularClassSymbol>): Boolean {
    if (origin != FirDeclarationOrigin.Source || superclassUsesThis(session)) return false
    val visitor = QuietCodeVisitor(session, inProgress)
    for (declaration in fir.declarations) when (declaration) {
        is FirProperty -> {
            if (declaration.delegate != null) return false
            declaration.initializer?.accept(visitor)
        }
        is FirAnonymousInitializer -> declaration.body?.accept(visitor)
        is FirConstructor -> {
            declaration.delegatedConstructor?.accept(visitor)
            declaration.valueParameters.forEach { it.defaultValue?.accept(visitor) }
            declaration.body?.accept(visitor)
        }
        else -> {}
    }
    return visitor.isQuiet
}

/**
 * Looks for code that may run other code of the program or change an object other than the one under construction. A
 * construction of a class in [inProgress] counts as such code, and a `preconditions` block, which never runs, does not.
 */
private class QuietCodeVisitor(
    private val session: FirSession, private val inProgress: Set<FirRegularClassSymbol>,
) : FirVisitorVoid() {
    var isQuiet = true
        private set

    override fun visitElement(element: FirElement) {
        if (!isQuiet || element.isPreconditionsCall()) return
        if (element.isQuiet()) element.acceptChildren(this) else isQuiet = false
    }

    private fun FirElement.isPreconditionsCall(): Boolean =
        this is FirFunctionCall && (toResolvedCallableSymbol() as? FirFunctionSymbol<*>)?.isFormverFunctionNamed("preconditions") == true

    private fun FirElement.isQuiet(): Boolean = when (this) {
        is FirLiteralExpression, is FirThisReceiverExpression, is FirBlock, is FirArgumentList, is FirWhenExpression, is FirWhenBranch,
        is FirBooleanOperatorExpression, is FirComparisonExpression -> true
        is FirEqualityOperatorCall -> operation == FirOperation.IDENTITY || operation == FirOperation.NOT_IDENTITY ||
            arguments.all { it.resolvedType.isPlainValue }
        is FirVariableAssignment -> (lValue as? FirPropertyAccessExpression)?.dispatchReceiver is FirThisReceiverExpression
        is FirPropertyAccessExpression -> when (val symbol = toResolvedCallableSymbol()) {
            is FirValueParameterSymbol -> true
            is FirPropertySymbol -> symbol.accessKeepsSharedState(session, receiverOwned = dispatchReceiver is FirThisReceiverExpression)
            else -> false
        }
        is FirDelegatedConstructorCall -> isThis || calleeReference.toResolvedConstructorSymbol()?.isLibraryDeclaration() == true
        is FirFunctionCall -> when (val callee = toResolvedCallableSymbol()) {
            is FirConstructorSymbol -> !callee.constructsAlwaysShared(session) && callee.keepsSharedState(session, inProgress)
            else -> callee?.keepsSharedState() == true || callee?.isPure(session) == true
        }
        else -> this is FirReference || this is FirTypeRef
    }
}
