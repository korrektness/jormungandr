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
import org.jetbrains.kotlin.fir.scopes.FirTypeScope
import org.jetbrains.kotlin.fir.scopes.ProcessorAction
import org.jetbrains.kotlin.fir.scopes.ScopeFunctionRequiresPrewarm
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.formver.core.isDeclaredObserverOrOverride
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
            if (member.specOfTargetName(context.session) != null) return@processFunctionsByName
            val declarations = member.overrideFamily()
            val implementation = declarations.implementation() ?: return@processFunctionsByName
            val forwardedTo = implementation.forwardedMember
            val pure = implementation.isPure(context.session)
            val invalidObserver = if (pure) forwardedTo != null else member.isDeclaredObserverOrOverride()
            if (invalidObserver) return@processFunctionsByName
            if (implementation.getContainingClassSymbol() == this && implementation.origin == FirDeclarationOrigin.Source) return@processFunctionsByName
            val executed = forwardedTo ?: implementation
            if (implementation.isGeneratedMember) {
                val generated = scope.contractsOfGenerated(implementation)
                if (generated.isNotEmpty()) obligations += InheritedImplementationObligation(implementation, generated)
                return@processFunctionsByName
            }
            val specified = declarations.mapNotNull { it.specificationOwner() } + executed.weakenedDeclarations(declarations, config)
            val contracts = if (forwardedTo == null && (pure || implementation.fir.body == null)) {
                specified.distinct() - implementation.contractsProvedElsewhere()
            } else specified.distinct().ifEmpty {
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

/** The member of this override family that a call runs: the concrete one that no other concrete one overrides. */
context(context: CheckerContext)
private fun Set<FirNamedFunctionSymbol>.implementation(): FirNamedFunctionSymbol? {
    val concrete = filterNot { it.isIntersectionOverride }.map { it.unwrapFakeOverrides() }.distinct()
        .filter { it.forwardedMember != null || !it.isAbstract }
    return concrete.firstOrNull { candidate -> concrete.none { it != candidate && candidate in it.overrideFamily() } }
}

/** Whether the compiler generates this member of a data or value class. */
internal val FirNamedFunctionSymbol.isGeneratedMember: Boolean
    get() = origin is FirDeclarationOrigin.Synthetic

/**
 * The contracts that [member], generated for the class of this scope, must be proved to refine, as a written override
 * must. The declarations that it overrides are known to the scope only.
 */
context(context: CheckerContext)
private fun FirTypeScope.contractsOfGenerated(member: FirNamedFunctionSymbol): List<FirNamedFunctionSymbol> {
    val overridden = linkedSetOf<FirNamedFunctionSymbol>()
    processDirectOverriddenFunctionsWithBaseScope(member) { declaration, _ ->
        if (declaration.isIntersectionOverride) overridden += declaration.overriddenDeclarations() else overridden += declaration
        ProcessorAction.NEXT
    }
    return overridden.filter { it.mustBeRefinedBy(null) }.map { it.callerContract() }
}

/**
 * The contracts that this implementation satisfies in every class that inherits it: those checked where it is declared,
 * or for a library member, those of the external models of the declarations that it overrides.
 */
context(context: CheckerContext)
private fun FirNamedFunctionSymbol.contractsProvedElsewhere(): Set<FirNamedFunctionSymbol> =
    overrideFamily().mapNotNullTo(mutableSetOf()) { it.specificationOwner() }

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
