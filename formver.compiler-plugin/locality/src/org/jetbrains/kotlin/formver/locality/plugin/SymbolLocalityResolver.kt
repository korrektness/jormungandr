/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.locality.plugin

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.formver.intrinsics.plugin.isStringBuilderClearReceiver
import org.jetbrains.kotlin.formver.intrinsics.plugin.isArrayBulkReceiver
import org.jetbrains.kotlin.formver.intrinsics.plugin.isArraySearchReceiver
import org.jetbrains.kotlin.formver.intrinsics.plugin.isGenericArrayLastIndexReceiver
import org.jetbrains.kotlin.formver.intrinsics.plugin.isArrayIndicesReceiver
import org.jetbrains.kotlin.formver.intrinsics.plugin.isArrayCopyDestination
import org.jetbrains.kotlin.formver.common.externalSpecificationSymbol
import org.jetbrains.kotlin.formver.common.isNonRetainingStdlibMember
import org.jetbrains.kotlin.KtFakeSourceElementKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.declarations.utils.isInline
import org.jetbrains.kotlin.fir.resolve.dfa.controlFlowGraph
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirReceiverParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.fir.symbols.resolvedControlFlowGraphReference
import org.jetbrains.kotlin.fir.types.ConeErrorType
import org.jetbrains.kotlin.formver.readonly.plugin.isInSpecification
import org.jetbrains.kotlin.formver.readonly.plugin.isReadOnlyBorrowed
import org.jetbrains.kotlin.formver.readonly.plugin.isUniquePredArgument
import org.jetbrains.kotlin.formver.type.plugin.SymbolTypeFactResolver

/**
 * Whether [function] is an inline function called from a specification. The call is inlined into an expression,
 * which reads its arguments and stores none of them. A specification inside [function]'s own body is not such a
 * call: there its parameters keep their declared locality.
 */
context(context: CheckerContext)
private fun isInlinedIntoSpecification(function: FirBasedSymbol<*>?): Boolean =
    function is FirFunctionSymbol<*> && function.isInline && context.isInSpecification() &&
        function !in context.containingDeclarations

private fun FirReceiverParameterSymbol.isBorrowedIntrinsicReceiver(session: FirSession): Boolean =
    isStringBuilderClearReceiver(session) || isArrayBulkReceiver(session) || isArraySearchReceiver(session) ||
        isGenericArrayLastIndexReceiver(session) || isArrayIndicesReceiver(session)

context(context: CheckerContext)
private fun FirValueParameterSymbol.isBorrowedParameter(): Boolean =
    isReadOnlyBorrowed(context.session) || isArrayCopyDestination(context.session) || isInlinedIntoSpecification(containingDeclarationSymbol) ||
        containingDeclarationSymbol.isNonRetainingStdlibMember(context.session)

context(context: CheckerContext)
private fun FirReceiverParameterSymbol.isBorrowedReceiver(): Boolean =
    isReadOnlyBorrowed(context.session) || isBorrowedIntrinsicReceiver(context.session) ||
        isInlinedIntoSpecification(containingDeclarationSymbol) ||
        containingDeclarationSymbol.isNonRetainingStdlibMember(context.session)

context(context: CheckerContext)
fun FirReceiverParameterSymbol.resolveLocality(): Locality =
    if (isBorrowedReceiver()) Locality.Local else externalSpecificationSymbol(context.session).resolvedType.locality

internal object ReceiverLocalityResolver :
    SymbolTypeFactResolver<Locality, FirReceiverParameterSymbol> {
    context(context: CheckerContext)
    override fun resolveTypeFactOf(symbol: FirReceiverParameterSymbol): Locality =
        symbol.resolveLocality()
}

context(context: CheckerContext)
internal fun FirFunctionSymbol<*>.resolveScopeLocality(): Locality {
    val graph = resolvedControlFlowGraphReference?.controlFlowGraph
        ?: return Locality.Global

    return graph.resolveScopeLocality()
}

context(context: CheckerContext)
fun FirVariableSymbol<*>.resolveLocality(): Locality {
    if (resolvedReturnType is ConeErrorType) return Locality.Global

    if (this is FirValueParameterSymbol && isBorrowedParameter()) return Locality.Local

    if (resolvedReturnTypeRef.source?.kind !is KtFakeSourceElementKind.ImplicitTypeRef) {
        return externalSpecificationSymbol(context.session).resolvedReturnType.locality
    }

    return resolvedInitializer?.resolveLocality() ?: resolvedReturnType.locality
}

context(context: CheckerContext)
fun FirCallableSymbol<*>.resolveLocality(): Locality =
    when (this) {
        is FirVariableSymbol<*> -> resolveLocality()
        is FirFunctionSymbol<*> -> resolveScopeLocality()
        else -> Locality.Global
    }

/** Resolves call argument locality; `UniquePred` borrows only when interpreted in a specification. */
internal object CallParameterLocalityResolver : SymbolTypeFactResolver<Locality, FirValueParameterSymbol> {
    context(context: CheckerContext)
    override fun resolveTypeFactOf(symbol: FirValueParameterSymbol): Locality =
        if (symbol.isUniquePredArgument && context.isInSpecification()) Locality.Local else symbol.resolveLocality()
}

internal object VariableLocalityResolver :
    SymbolTypeFactResolver<Locality, FirVariableSymbol<*>> {
    context(context: CheckerContext)
    override fun resolveTypeFactOf(symbol: FirVariableSymbol<*>): Locality =
        symbol.resolveLocality()
}
