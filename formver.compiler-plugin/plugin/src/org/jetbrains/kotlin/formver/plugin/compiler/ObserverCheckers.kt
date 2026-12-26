/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.descriptors.isInterface
import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.formver.common.*
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirCallableDeclarationChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirRegularClassChecker
import org.jetbrains.kotlin.fir.analysis.checkers.directOverriddenSymbolsSafe
import org.jetbrains.kotlin.fir.declarations.FirCallableDeclaration
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.FirRegularClass
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.utils.isInterface
import org.jetbrains.kotlin.fir.declarations.utils.isOverride
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.formver.core.isGhostObserver
import org.jetbrains.kotlin.formver.locality.plugin.Implementation
import org.jetbrains.kotlin.formver.locality.plugin.MemberPair
import org.jetbrains.kotlin.formver.locality.plugin.memberPairs
import org.jetbrains.kotlin.formver.core.isPure
import org.jetbrains.kotlin.formver.core.isDeclaredObserverOrOverride
import org.jetbrains.kotlin.formver.core.isObserverOrOverride
import org.jetbrains.kotlin.formver.readonly.plugin.isLawfulEqualityMember

/**
 * Whether the class of this pair makes the implementation implement the promise without declaring that: with a `by` clause
 * of its own, or with a member that it inherits or has generated and that does not override the promise where it is declared.
 */
internal val MemberPair.isImplicit: Boolean
    get() = isIntroducedByOwner && when (val implementation = implementation) {
        is Implementation.Written, is Implementation.Abstract -> false
        is Implementation.Forwarded -> promise != implementation.symbol
        else -> !isOverriddenWhereDeclared
    }

private val FirCallableSymbol<*>.isInInterface: Boolean
    get() = (getContainingClassSymbol() as? FirClassSymbol<*>)?.classKind?.isInterface == true


context(context: CheckerContext)
internal fun FirCallableDeclaration.overriddenGhostObserver(): FirCallableSymbol<*>? =
    if (isOverride) symbol.directOverriddenSymbolsSafe().map { it.unwrapFakeOverrides() }
        .firstOrNull { it.isGhostObserver(context.session) } else null

/**
 * Reports a member declaration that breaks a rule on observers: a ghost observer has no interface overrides; an override of an
 * observer is `@Pure`, and a concrete implementation has a body; a `@Pure` override overrides only observers and
 * their overrides, unless `@LawfulEquality` makes it pure.
 */
object ObserverDeclarationChecker : FirCallableDeclarationChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirCallableDeclaration) {
        if (declaration !is FirNamedFunction && declaration !is FirProperty) return
        val overridden = if (declaration.isOverride) declaration.symbol.directOverriddenSymbolsSafe() else emptyList()
        val violation = declaration.overriddenGhostObserver()?.takeIf { declaration.symbol.isInInterface }
            ?.let { KotlinCondition.Observer(ObserverRule.GHOST_OVERRIDE, it) } ?: violation(declaration, overridden)
        if (violation != null) reporter.reportObserver(declaration.source, violation)
    }

    context(context: CheckerContext)
    @OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)
    private fun violation(declaration: FirCallableDeclaration, overridden: List<FirCallableSymbol<*>>): KotlinCondition.Observer? {
        val symbol = declaration.symbol
        val isPure = symbol.isPure(context.session)
        val overridesObserver = overridden.any { it.isDeclaredObserverOrOverride() }
        if (declaration is FirProperty && declaration.isVar && isPure) return KotlinCondition.Observer(ObserverRule.MUTABLE_PURE_PROPERTY)
        if (overridesObserver && !isPure) return KotlinCondition.Observer(ObserverRule.IMPURE_OVERRIDE)
        if (isPure && !symbol.isLawfulEqualityMember(context.session)) {
            overridden.firstOrNull { !it.isObserverOrOverride() }?.let {
                return KotlinCondition.Observer(ObserverRule.NON_OBSERVER_OVERRIDE, it)
            }
        }
        return null
    }
}

/**
 * Reports a class that implements an observer without declaring the implementation: by delegation, which gives the
 * implementation no body, or with a member that is not `@Pure` and that it inherits or the compiler generates. The
 * member pairs of the class say which implementation runs for which observer.
 */
object ObserverImplementationChecker : FirRegularClassChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirRegularClass) {
        if (declaration.isInterface) return
        val violations = declaration.symbol.memberPairs(expect = null).groupBy { it.member }.values.mapNotNull { pairs ->
            pairs.firstNotNullOfOrNull { ghostOverride(it) } ?: pairs.firstNotNullOfOrNull { violation(it) }
        }
        violations.distinct().forEach { reporter.reportObserver(declaration.source, it) }
    }

    context(context: CheckerContext)
    private fun ghostOverride(pair: MemberPair): KotlinCondition.Observer? =
        if (pair.isImplicit && pair.promise.isGhostObserver(context.session))
            KotlinCondition.Observer(ObserverRule.GHOST_OVERRIDE, pair.promise) else null

    context(context: CheckerContext)
    private fun violation(pair: MemberPair): KotlinCondition.Observer? {
        if (!pair.isImplicit || !pair.promise.isDeclaredObserverOrOverride()) return null
        val code = pair.implementation.symbol
        return when {
            pair.implementation is Implementation.Forwarded -> KotlinCondition.Observer(ObserverRule.DELEGATED_IMPLEMENTATION, pair.member)
            !code.isPure(context.session) && !code.isObserverOrOverride() ->
                KotlinCondition.Observer(ObserverRule.IMPURE_IMPLEMENTATION, pair.member, code)
            else -> null
        }
    }
}
