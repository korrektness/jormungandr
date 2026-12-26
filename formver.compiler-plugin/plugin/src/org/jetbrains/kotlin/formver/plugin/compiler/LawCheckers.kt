/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.plugin.compiler

import kotlinx.collections.immutable.persistentSetOf
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.descriptors.isInterface
import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.fir.unwrapSubstitutionOverrides
import org.jetbrains.kotlin.formver.common.*
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirClassChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirClassLikeChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirNamedFunctionChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirRegularClassChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirTypeParameterChecker
import org.jetbrains.kotlin.fir.analysis.checkers.directOverriddenSymbolsSafe
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirRegularClass
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.FirAnonymousFunction
import org.jetbrains.kotlin.fir.declarations.FirClass
import org.jetbrains.kotlin.fir.declarations.FirClassLikeDeclaration
import org.jetbrains.kotlin.fir.declarations.FirTypeParameter
import org.jetbrains.kotlin.fir.declarations.utils.isOverride
import org.jetbrains.kotlin.fir.declarations.utils.isConst
import org.jetbrains.kotlin.fir.declarations.utils.isCompanion
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.resolve.symbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassLikeSymbol
import org.jetbrains.kotlin.formver.locality.plugin.Implementation
import org.jetbrains.kotlin.formver.locality.plugin.MemberPair
import org.jetbrains.kotlin.formver.locality.plugin.actualPair
import org.jetbrains.kotlin.formver.locality.plugin.matchedExpectClass
import org.jetbrains.kotlin.formver.locality.plugin.memberPairs
import org.jetbrains.kotlin.formver.locality.plugin.suppliedClass
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.types.ConeTypeParameterType
import org.jetbrains.kotlin.fir.types.contains
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.isBoolean
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.core.conversion.constructionFailures
import org.jetbrains.kotlin.formver.core.conversion.isLawOrOverride
import org.jetbrains.kotlin.formver.core.conversion.lawFailures
import org.jetbrains.kotlin.formver.core.conversion.ownClassLaws
import org.jetbrains.kotlin.formver.core.conversion.hasSuperclassLaws
import org.jetbrains.kotlin.formver.core.conversion.isLawValueOperation
import org.jetbrains.kotlin.formver.core.conversion.classLawObserverBody
import org.jetbrains.kotlin.formver.core.conversion.classLawObserverFailure
import org.jetbrains.kotlin.formver.core.conversion.hasAccessorMethods
import org.jetbrains.kotlin.formver.core.conversion.isLawReadableFrom
import org.jetbrains.kotlin.formver.core.isInvariantBuilderFunctionNamed
import org.jetbrains.kotlin.formver.core.conversion.runsReadOfSharedVar
import org.jetbrains.kotlin.formver.core.conversion.runsReadOfUnprotectedChildVar
import org.jetbrains.kotlin.formver.core.conversion.runsUnconvertedReadOfSharedVar
import org.jetbrains.kotlin.formver.core.conversion.synchronizesThreads
import org.jetbrains.kotlin.formver.core.isLaw
import org.jetbrains.kotlin.formver.core.isObserverOrOverride
import org.jetbrains.kotlin.formver.core.isGhostObserver
import org.jetbrains.kotlin.formver.core.isPure
import org.jetbrains.kotlin.formver.readonly.plugin.canDeclareLawfulEquality
import org.jetbrains.kotlin.formver.readonly.plugin.isLawfulEquality
import org.jetbrains.kotlin.formver.readonly.plugin.isMarkedLawfulEquality
import org.jetbrains.kotlin.formver.readonly.plugin.lawfulEquality
import org.jetbrains.kotlin.formver.readonly.plugin.lawfulTypeParameters
import org.jetbrains.kotlin.formver.uniqueness.plugin.heldArraySymbol
import org.jetbrains.kotlin.formver.uniqueness.plugin.isArrayElementAccess

object LawImplementationChecker : FirRegularClassChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirRegularClass) {
        if (declaration.symbol.isMarkedLawfulEquality(context.session) && declaration.symbol.lawfulEquality(context.session) == null) {
            val rule = if (declaration.symbol.canDeclareLawfulEquality) LawRule.EQUALITY_MEMBERS else LawRule.EQUALITY_CLASS
            reporter.reportLaw(declaration.source, KotlinCondition.Law(rule, declaration.symbol))
        }
        if (!declaration.classKind.isInterface &&
            (declaration.symbol.ownClassLaws(context.session).isNotEmpty() || declaration.symbol.hasSuperclassLaws(context.session))) {
            val failures = constructionFailures(declaration.symbol, context.session)
            failures.forEach { reporter.reportLaw(declaration.source, it) }
        }
        val implicit = declaration.symbol.memberPairs(expect = null).filter { pair ->
            pair.promise.isLaw(context.session) && pair.isImplicit &&
                (pair.implementation is Implementation.Forwarded || !pair.implementation.symbol.isLawOrOverride())
        }
        implicit.map { it.member }.distinct().forEach {
            reporter.reportLaw(declaration.source, KotlinCondition.Law(LawRule.IMPLICIT_OVERRIDE, it))
        }
    }
}

object LawfulTypeParameterChecker : FirTypeParameterChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirTypeParameter) {
        val symbol = declaration.symbol
        if (symbol.isMarkedLawfulEquality(context.session) && !symbol.isLawfulEquality(context.session)) {
            reporter.reportLaw(declaration.source, KotlinCondition.Law(LawRule.EQUALITY_TYPE_PARAMETER, symbol.containingDeclarationSymbol))
        }
    }
}

/**
 * Reports each member of [pairs] whose `@LawfulEquality` type parameters differ from those of a promise that the member is
 * not checked against where it is declared: on the member when [owner] declares it, and at [site] otherwise.
 */
context(context: CheckerContext, reporter: DiagnosticReporter)
private fun reportLawfulTypeParameterMismatches(pairs: List<MemberPair>, owner: FirClassLikeSymbol<*>?, site: KtSourceElement?) {
    val mismatching = pairs.filter { pair ->
        val member = pair.member as? FirNamedFunctionSymbol
        val promise = pair.promiseInSupertype as? FirNamedFunctionSymbol
        member != null && promise != null && pair.isIntroducedByOwner && !pair.isOverriddenWhereDeclared &&
            member.typeParameterSymbols.size + promise.typeParameterSymbols.size > 0 &&
            promise.lawfulTypeParameters(context.session) != member.lawfulTypeParameters(context.session)
    }
    for (member in mismatching.map { it.member }.distinct()) {
        val written = member.origin == FirDeclarationOrigin.Source && member.getContainingClassSymbol() == owner
        reporter.reportLaw(member.source.takeIf { written } ?: site, KotlinCondition.Law(LawRule.EQUALITY_OVERRIDE, member))
    }
}

/** Checks that each member of a class has the `@LawfulEquality` type parameters of every declaration it overrides. */
object LawfulOverrideChecker : FirClassChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirClass) {
        if (declaration.symbol.resolvedSuperTypes.any { supertype -> supertype.contains { type ->
                type is ConeTypeParameterType && type.lookupTag.symbol.containingDeclarationSymbol is FirRegularClassSymbol &&
                        type.lookupTag.symbol.isLawfulEquality(context.session)
            } }) {
            reporter.reportLaw(declaration.source, KotlinCondition.Law(LawRule.EQUALITY_TYPE_PARAMETER_SUPERTYPE, declaration.symbol))
        }
        reportLawfulTypeParameterMismatches(declaration.symbol.memberPairs(expect = null), declaration.symbol, declaration.source)
    }
}

/** Checks that an `actual` top-level function has the `@LawfulEquality` type parameters of its `expect` function, which callers in common code see. */
object LawfulActualFunctionChecker : FirNamedFunctionChecker(MppCheckerKind.Platform) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirNamedFunction) {
        reportLawfulTypeParameterMismatches(listOfNotNull(declaration.symbol.actualPair()), null, declaration.source)
    }
}

/**
 * Checks that each member that an `actual` class or type alias supplies, itself or by inheritance, has the
 * `@LawfulEquality` type parameters of the member of the `expect` class, which callers in common code see.
 */
object LawfulActualClassChecker : FirClassLikeChecker(MppCheckerKind.Platform) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirClassLikeDeclaration) {
        val expect = declaration.symbol.matchedExpectClass() ?: return
        val supplied = declaration.symbol.suppliedClass() ?: return
        reportLawfulTypeParameterMismatches(supplied.memberPairs(expect).filter { it.isExpect }, declaration.symbol, declaration.source)
    }
}

object LawDeclarationChecker : FirNamedFunctionChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirNamedFunction) {
        declaration.symbol.lawFailures().forEach { reporter.reportLaw(it.source, it.condition, it.related) }
    }
}
