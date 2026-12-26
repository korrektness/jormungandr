/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.locality.plugin

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirEnumEntry
import org.jetbrains.kotlin.fir.declarations.FirResolvePhase
import org.jetbrains.kotlin.fir.declarations.impl.FirDefaultPropertyGetter
import org.jetbrains.kotlin.fir.declarations.impl.FirDefaultPropertySetter
import org.jetbrains.kotlin.fir.declarations.utils.hasBackingField
import org.jetbrains.kotlin.fir.declarations.utils.isAbstract
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.resolve.ScopeSession
import org.jetbrains.kotlin.fir.scopes.FirTypeScope
import org.jetbrains.kotlin.fir.scopes.ProcessorAction
import org.jetbrains.kotlin.fir.scopes.unsubstitutedScope
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.unwrapFakeOverrides

private fun FirClassSymbol<*>.constructionScope(session: FirSession): FirTypeScope =
    unsubstitutedScope(session, ScopeSession(), false, FirResolvePhase.BODY_RESOLVE)

private fun FirTypeScope.constructionMember(callee: FirCallableSymbol<*>): FirCallableSymbol<*>? {
    val candidates = mutableListOf<FirCallableSymbol<*>>()
    when (callee) {
        is FirNamedFunctionSymbol -> processFunctionsByName(callee.name) { candidates += it }
        is FirPropertySymbol -> processPropertiesByName(callee.name) { candidates += it }
        else -> return null
    }
    val target = callee.unwrapFakeOverrides()
    return candidates.singleOrNull { target in overriddenBy(it) }
}

/**
 * The real declaration that implements [callee] in the constructed class's member scope, or null when no member, or
 * more than one, overrides it, as for fields and for Java getters accessed as synthetic properties.
 */
fun FirClassSymbol<*>.effectiveConstructionMember(callee: FirCallableSymbol<*>, session: FirSession): FirCallableSymbol<*>? =
    constructionScope(session).constructionMember(callee)?.unwrapFakeOverrides()

/** The real declarations, from any supertype, that the [effectiveConstructionMember] of [callee] is or overrides. */
fun FirClassSymbol<*>.constructionMemberFamily(callee: FirCallableSymbol<*>, session: FirSession): Set<FirCallableSymbol<*>> {
    val scope = constructionScope(session)
    return scope.constructionMember(callee)?.let(scope::overriddenBy).orEmpty()
}

/** Whether no subclass, or enum entry with a body, can override a member of this class. */
@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
val FirClassSymbol<*>.isClosedForConstruction: Boolean
    get() = (this !is FirRegularClassSymbol || isFinal) && fir.declarations.none { it is FirEnumEntry && it.initializer != null }

/**
 * Whether the constructed class fixes the implementation of [callee]. Fields never dispatch. A function or property is
 * fixed when the member scope resolves it to exactly one [effectiveConstructionMember] and that member or the class is
 * final.
 */
fun FirClassSymbol<*>.isFixedConstructionDispatch(callee: FirCallableSymbol<*>, session: FirSession): Boolean {
    if (callee !is FirNamedFunctionSymbol && callee !is FirPropertySymbol) return true
    val member = effectiveConstructionMember(callee, session) ?: return false
    return isClosedForConstruction || member.isFinal
}

/**
 * Whether an access to [property] on an object of this class under construction reaches a backing field and no accessor
 * code: the implementation is fixed, has a backing field, and its getter, when [reads], and its setter, when [writes],
 * are the default ones.
 */
@OptIn(SymbolInternals::class)
fun FirClassSymbol<*>.reachesBackingField(
    property: FirPropertySymbol,
    session: FirSession,
    reads: Boolean = true,
    writes: Boolean = true,
): Boolean {
    val declared = property.unwrapFakeOverrides()
    // A final property is its own implementation, including a private one that this class's member scope omits.
    val member = if (declared.isFinal) declared else {
        val effective = effectiveConstructionMember(declared, session) as? FirPropertySymbol ?: return false
        if (!isFixedConstructionDispatch(effective, session)) return false
        effective
    }
    return !member.isAbstract && member.hasBackingField &&
        (!reads || member.getterSymbol?.fir.let { it == null || it is FirDefaultPropertyGetter }) &&
        (!writes || member.setterSymbol?.fir.let { it == null || it is FirDefaultPropertySetter })
}

private fun FirTypeScope.overriddenBy(member: FirCallableSymbol<*>): Set<FirCallableSymbol<*>> {
    val family = linkedSetOf<FirCallableSymbol<*>>()
    collectOverridden(member, mutableSetOf(), family)
    return family
}

private fun FirTypeScope.collectOverridden(
    member: FirCallableSymbol<*>,
    visited: MutableSet<FirCallableSymbol<*>>,
    family: MutableSet<FirCallableSymbol<*>>,
) {
    if (!visited.add(member)) return
    family.add(member.unwrapFakeOverrides())
    fun collect(overridden: FirCallableSymbol<*>, baseScope: FirTypeScope): ProcessorAction {
        baseScope.collectOverridden(overridden, visited, family)
        return ProcessorAction.NEXT
    }
    when (member) {
        is FirNamedFunctionSymbol -> processDirectOverriddenFunctionsWithBaseScope(member, ::collect)
        is FirPropertySymbol -> processDirectOverriddenPropertiesWithBaseScope(member, ::collect)
        else -> Unit
    }
}
