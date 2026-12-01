/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.descriptors.isInterface
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.resolve.toClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.formver.core.isLaw
import org.jetbrains.kotlin.formver.plugin.Borrowed
import org.jetbrains.kotlin.formver.plugin.Unique

/** The distinct laws declared along a type's supertype graph. */
context(ctx: CheckerContext)
fun FirRegularClassSymbol.interfaceLaws(): List<FirNamedFunctionSymbol> {
    val visited: @Unique HierarchyVisits<FirRegularClassSymbol> = HierarchyVisits()
    val laws = mutableListOf<FirNamedFunctionSymbol>()
    collectInterfaceLaws(ctx.session, visited, laws)
    return laws
}

@OptIn(DirectDeclarationsAccess::class)
private fun FirRegularClassSymbol.collectInterfaceLaws(
    session: FirSession,
    visited: @Unique @Borrowed HierarchyVisits<FirRegularClassSymbol>,
    laws: @Unique @Borrowed MutableList<FirNamedFunctionSymbol>,
) {
    if (!visited.mark(this)) return
    if (classKind.isInterface) {
        for (symbol in declarationSymbols) {
            if (symbol is FirNamedFunctionSymbol && symbol.isLaw(session)) {
                if (laws.size == Int.MAX_VALUE) throw OutOfMemoryError("Interface law list exceeds the maximum list size.")
                laws.add(symbol)
            }
        }
    }
    for (type in resolvedSuperTypes) {
        val parent = type.toClassSymbol(session) as? FirRegularClassSymbol ?: continue
        parent.collectInterfaceLaws(session, visited, laws)
    }
}
