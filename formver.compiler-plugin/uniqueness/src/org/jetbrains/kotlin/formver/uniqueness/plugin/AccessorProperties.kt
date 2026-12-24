/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.impl.FirDefaultPropertyGetter
import org.jetbrains.kotlin.fir.declarations.impl.FirDefaultPropertySetter
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.isIntersectionOverride
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.resolve.toClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol

/**
 * Whether [this] property has a custom getter, or is a `var` with a custom setter.
 */
@OptIn(SymbolInternals::class)
val FirPropertySymbol.isCustom: Boolean
    get() {
        val getter = getterSymbol?.fir
        val setter = setterSymbol?.fir
        return if (isVal) getter !is FirDefaultPropertyGetter
        else getter !is FirDefaultPropertyGetter || setter !is FirDefaultPropertySetter
    }

/**
 * Whether [this] property can use default storage: it represents a single property with default accessors and is
 * final or declared in a final class. An intersection override, a delegated property and a member that a class
 * delegates with `by` have no storage of their own.
 */
fun FirPropertySymbol.isGuaranteedDefault(session: FirSession): Boolean {
    if (isIntersectionOverride || hasDelegate) return false
    if (unwrapFakeOverrides().origin is FirDeclarationOrigin.Delegated) return false
    val classSymbolFinal = dispatchReceiverType?.toClassSymbol(session)?.isFinal ?: false
    return (isFinal || classSymbolFinal) && !isCustom
}

/**
 * The property [this] expression reads or writes through an accessor call, or `null` when it accesses a local,
 * a field, or something other than a property.
 */
fun FirQualifiedAccessExpression.accessorCallProperty(session: FirSession): FirPropertySymbol? {
    val symbol = calleeReference.symbol as? FirPropertySymbol ?: return null
    return symbol.takeUnless { it.isLocal || it.isGuaranteedDefault(session) }
}
