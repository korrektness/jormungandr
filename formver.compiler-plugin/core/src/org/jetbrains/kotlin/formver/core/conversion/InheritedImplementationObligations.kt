/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.directOverriddenSymbolsSafe
import org.jetbrains.kotlin.fir.analysis.checkers.unsubstitutedScope
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.delegatedWrapperData
import org.jetbrains.kotlin.fir.isIntersectionOverride
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.formver.common.PluginConfiguration
import org.jetbrains.kotlin.fir.declarations.utils.isAbstract
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.scopes.ScopeFunctionRequiresPrewarm
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.formver.core.isObserverOrOverride
import org.jetbrains.kotlin.formver.core.isPure
import org.jetbrains.kotlin.formver.locality.plugin.ownsDispatchReceiver

/**
 * A runtime implementation and the contracts inherited by its receiving class. When [implementation] is generated for a
 * `by` clause, [forwardedTo] is the member of the delegate that it calls.
 */
data class InheritedImplementationObligation(
    val implementation: FirNamedFunctionSymbol,
    val contracts: List<FirNamedFunctionSymbol>,
    val forwardedTo: FirNamedFunctionSymbol? = null,
)

context(context: CheckerContext)
internal fun FirNamedFunctionSymbol.overrideFamily(): Set<FirNamedFunctionSymbol> {
    val declarations = linkedSetOf<FirNamedFunctionSymbol>()
    fun collect(symbol: FirNamedFunctionSymbol) {
        if (declarations.add(symbol)) symbol.directOverriddenSymbolsSafe().filterIsInstance<FirNamedFunctionSymbol>().forEach(::collect)
    }
    collect(this)
    return declarations
}

context(context: CheckerContext)
@OptIn(ScopeFunctionRequiresPrewarm::class, SymbolInternals::class)
fun FirRegularClassSymbol.inheritedImplementationObligations(config: PluginConfiguration): List<InheritedImplementationObligation> {
    val scope = unsubstitutedScope()
    val obligations = mutableListOf<InheritedImplementationObligation>()
    var hasObserver = false
    for (name in scope.getCallableNames()) {
        scope.processFunctionsByName(name) { if (it.isObserverOrOverride()) hasObserver = true }
        scope.processPropertiesByName(name) { if (it.isObserverOrOverride()) hasObserver = true }
    }
    val checksImplicitContracts = hasObserver || ownClassLaws(context.session).isNotEmpty() || hasSuperclassLaws(context.session)
    for (name in scope.getCallableNames()) {
        scope.processFunctionsByName(name) { member ->
            if (member.isObserverOrOverride() || member.specOfTargetName(context.session) != null) return@processFunctionsByName
            val declarations = member.overrideFamily()
            val implementation = declarations.asSequence().map { it.unwrapFakeOverrides() }
                .firstOrNull { it.forwardedMember != null || !it.isAbstract && it.fir.body != null } ?: return@processFunctionsByName
            val forwardedTo = implementation.forwardedMember
            if (implementation.isPure(context.session)) return@processFunctionsByName
            if (forwardedTo == null && implementation.getContainingClassSymbol() == this) return@processFunctionsByName
            val executed = forwardedTo ?: implementation
            val contracts = (declarations.mapNotNull { it.specificationOwner() } + executed.weakenedDeclarations(declarations, config))
                .distinct().ifEmpty {
                    val checked = if (forwardedTo == null) checksImplicitContracts else forwardedTo.ownsReceiverInSource()
                    if (checked) listOf(executed) else emptyList()
                }
            if (contracts.isNotEmpty()) obligations += InheritedImplementationObligation(implementation, contracts, forwardedTo)
        }
    }
    return obligations.groupBy { it.implementation }.map { (implementation, entries) ->
        InheritedImplementationObligation(implementation, entries.flatMap { it.contracts }.distinct(), entries.first().forwardedTo)
    }
}

/** The member of the delegate that this member, generated for a `by` clause, calls; `null` for every other member. */
@OptIn(SymbolInternals::class)
private val FirNamedFunctionSymbol.forwardedMember: FirNamedFunctionSymbol?
    get() = fir.delegatedWrapperData?.wrapped?.symbol as? FirNamedFunctionSymbol

context(context: CheckerContext)
private fun FirNamedFunctionSymbol.ownsReceiverInSource(): Boolean =
    unwrapFakeOverrides().origin == FirDeclarationOrigin.Source && ownsDispatchReceiver(context.session)

/**
 * The source declarations among [declarations] without a specification that this function may fail to implement: it has a
 * specification, whose requirements their callers do not check, or it may throw where they are exception-free.
 */
context(context: CheckerContext)
private fun FirNamedFunctionSymbol.weakenedDeclarations(
    declarations: Set<FirNamedFunctionSymbol>, config: PluginConfiguration,
): List<FirNamedFunctionSymbol> {
    val specified = specificationOwner() != null
    val throws = config.exceptionFreeByDefault && unwrapFakeOverrides().origin != FirDeclarationOrigin.Source
    if (!specified && !throws) return emptyList()
    val refined = overrideFamily().mapTo(mutableSetOf()) { it.unwrapFakeOverrides() }
    return declarations.filter {
        it.origin == FirDeclarationOrigin.Source && it == it.unwrapFakeOverrides() && it !in refined && it.specificationOwner() == null &&
            it.specOfTargetName(context.session) == null
    }
}

/**
 * The members of this class whose implementation, inherited or generated for a `by` clause, has a platform-typed result
 * although a declaration that they override excludes null. Kotlin makes no check there.
 */
context(context: CheckerContext)
@OptIn(ScopeFunctionRequiresPrewarm::class)
fun FirRegularClassSymbol.uncheckedInheritedResults(): List<FirCallableSymbol<*>> {
    val scope = unsubstitutedScope()
    val unchecked = mutableListOf<FirCallableSymbol<*>>()
    fun check(member: FirCallableSymbol<*>) {
        val overridden = member.directOverriddenSymbolsSafe()
        val generated = member.unwrapFakeOverrides().origin == FirDeclarationOrigin.Delegated
        if (!generated && !member.isIntersectionOverride) return
        val implementation = if (generated) member.unwrapFakeOverrides() else overridden.firstOrNull { !it.unwrapFakeOverrides().isAbstract } ?: return
        if (overridden.any { implementation.resolvedReturnType.isUncheckedPlatformValueOf(it.resolvedReturnType, context.session) }) {
            unchecked += member
        }
    }
    for (name in scope.getCallableNames()) {
        scope.processFunctionsByName(name, ::check)
        scope.processPropertiesByName(name, ::check)
    }
    return unchecked
}
