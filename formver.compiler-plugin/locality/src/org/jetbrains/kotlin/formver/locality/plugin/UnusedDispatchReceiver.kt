/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.locality.plugin

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.FirClass
import org.jetbrains.kotlin.fir.declarations.utils.isExpect
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.declarations.utils.isOverride
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirSuperReceiverExpression
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.expressions.allReceiverExpressions
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.unwrapUseSiteSubstitutionOverrides
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.common.CalleeModel
import org.jetbrains.kotlin.formver.common.calleeModel

/**
 * Whether [this] is a member extension that cannot reach its dispatch receiver. A call lends such a function nothing of
 * the receiver, whatever [ownsDispatchReceiver] and [borrowsDispatchReceiver] say of its annotations, so the call may
 * pass a `@Unique` field of that receiver.
 *
 * The body must be known and be the one that runs, so the function is final and overrides nothing. `@SpecOf` rejects
 * extensions, so the body also holds the whole specification. A class declared in the function counts as a use.
 */
@OptIn(SymbolInternals::class)
fun FirBasedSymbol<*>.leavesDispatchReceiverUnused(session: FirSession): Boolean {
    val function = (this as? FirNamedFunctionSymbol)?.unwrapUseSiteSubstitutionOverrides()?.unwrapFakeOverrides() ?: return false
    if (function.receiverParameterSymbol == null || function.dispatchReceiverType == null) return false
    if (!function.isFinal || function.isOverride || function.isExpect) return false
    if (function.calleeModel(session) != CalleeModel.NONE) return false
    val declaration = function.fir
    if (declaration.body == null) return false
    return !DispatchReceiverUseFinder().also(declaration::accept).found
}

/** The receivers that [this] call passes to its callee: all but a dispatch receiver that the callee leaves unused. */
fun FirFunctionCall.lentReceivers(session: FirSession): List<FirExpression> =
    if (toResolvedCallableSymbol()?.leavesDispatchReceiverUnused(session) == true) listOfNotNull(extensionReceiver) + contextArguments
    else allReceiverExpressions

private class DispatchReceiverUseFinder : FirVisitorVoid() {
    var found = false
        private set

    override fun visitElement(element: FirElement) {
        if (found) return
        found = element is FirSuperReceiverExpression || element is FirClass ||
                element is FirThisReceiverExpression && element.calleeReference.boundSymbol is FirClassSymbol<*>
        if (!found) element.acceptChildren(this)
    }
}
