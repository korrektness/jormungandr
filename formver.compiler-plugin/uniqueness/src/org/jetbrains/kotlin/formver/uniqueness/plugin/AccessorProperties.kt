/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.formver.uniqueness.attribute.uniquenessAttribute
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.declarations.utils.isSealed
import org.jetbrains.kotlin.fir.declarations.utils.isAbstract
import org.jetbrains.kotlin.fir.declarations.getSealedClassInheritors
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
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
 * The implementations of [this] abstract `val` of a sealed source class or interface, when each is a `val` that
 * [isGuaranteedDefault]; `null` for any other property. A read of such a property gives the same value each time and runs
 * no code of the program, whichever class the receiver has.
 */
fun FirPropertySymbol.storedSealedImplementations(session: FirSession): List<FirPropertySymbol>? {
    val hasPlainGetter = receiverParameterSymbol == null && contextParameterSymbols.isEmpty()
    if (!isVal || !isAbstract || !hasPlainGetter) return null
    if (resolvedReturnType.attributes.uniquenessAttribute != null) return null
    val owner = dispatchReceiverType?.toRegularClassSymbol(session) ?: return null
    return if (owner.origin == FirDeclarationOrigin.Source) storedImplementationsBelow(owner, session) else null
}

@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
private fun FirPropertySymbol.storedImplementationsBelow(owner: FirRegularClassSymbol, session: FirSession): List<FirPropertySymbol>? {
    if (!owner.isSealed) return null
    return owner.fir.getSealedClassInheritors(session).flatMap { inheritor ->
        val cls = session.symbolProvider.getClassLikeSymbolByClassId(inheritor) as? FirRegularClassSymbol ?: return null
        val member = cls.declarationSymbols.filterIsInstance<FirPropertySymbol>()
            .singleOrNull { it.name == name && it.receiverParameterSymbol == null }
        when {
            member == null || member.isAbstract -> storedImplementationsBelow(cls, session) ?: return null
            member.isVal && member.isGuaranteedDefault(session) &&
                    member.resolvedReturnType.attributes.uniquenessAttribute == null -> listOf(member)
            else -> return null
        }
    }
}

/**
 * The property [this] expression reads or writes through an accessor call, or `null` when it accesses a local,
 * a field, or something other than a property.
 */
fun FirQualifiedAccessExpression.accessorCallProperty(session: FirSession): FirPropertySymbol? {
    val symbol = calleeReference.symbol as? FirPropertySymbol ?: return null
    return symbol.takeUnless { it.isLocal || it.isGuaranteedDefault(session) }
}
