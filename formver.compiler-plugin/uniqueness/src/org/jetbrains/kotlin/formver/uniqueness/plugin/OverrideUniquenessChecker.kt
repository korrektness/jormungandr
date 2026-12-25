/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.KtFakeSourceElementKind
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.formver.common.*
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirCallableDeclarationChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirClassChecker
import org.jetbrains.kotlin.fir.analysis.checkers.directOverriddenSymbolsSafe
import org.jetbrains.kotlin.fir.analysis.checkers.unsubstitutedScope
import org.jetbrains.kotlin.fir.declarations.FirCallableDeclaration
import org.jetbrains.kotlin.fir.declarations.FirClass
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.getSingleMatchedExpectForActualOrNull
import org.jetbrains.kotlin.fir.declarations.utils.isAbstract
import org.jetbrains.kotlin.fir.declarations.utils.isActual
import org.jetbrains.kotlin.fir.declarations.utils.isOverride
import org.jetbrains.kotlin.fir.delegatedWrapperData
import org.jetbrains.kotlin.fir.isIntersectionOverride
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.scopes.ScopeFunctionRequiresPrewarm
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.FirTypeRef
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.formver.locality.plugin.borrowsDispatchReceiver
import org.jetbrains.kotlin.formver.locality.plugin.locality
import org.jetbrains.kotlin.formver.locality.plugin.ownsDispatchReceiver
import org.jetbrains.kotlin.formver.plugin.Borrowed
import org.jetbrains.kotlin.formver.plugin.Unique
import org.jetbrains.kotlin.formver.uniqueness.attribute.uniquenessAttribute
import org.jetbrains.kotlin.formver.uniqueness.plugin.UniquenessErrors.ACTUAL_UNIQUENESS_MISMATCH
import org.jetbrains.kotlin.formver.uniqueness.plugin.UniquenessErrors.OVERRIDE_UNIQUENESS_MISMATCH

/**
 * Checks that an override repeats the `@Unique`, `@Borrowed` and `@Immutable` annotations of every declaration it directly overrides,
 * on its value and context parameters, extension receiver and result, and on the function itself for its dispatch receiver. The
 * dispatch receiver is not compared with a declaration bound by an external specification.
 */
object OverrideUniquenessChecker : FirCallableDeclarationChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirCallableDeclaration) {
        if (!declaration.isOverride) return
        val overridden = declaration.symbol.directOverriddenSymbolsSafe()
        val declared = overridden.filter {
            it.calleeModel(context.session) == CalleeModel.NONE
        }
        checkMatchingOwnership(declaration, overridden, OVERRIDE_UNIQUENESS_MISMATCH, receiverCounterparts = declared)
    }
}

/**
 * Checks the members of a class that no declaration of its own writes: each implementation that a class inherits for
 * another supertype, or that is generated for a `by` clause, has the annotations that [OverrideUniquenessChecker]
 * compares. A mismatch is reported on the class. Two library members are not compared, and a
 * library member that only borrows its receiver may implement a member without annotations for its receiver.
 */
object ImplicitOverrideUniquenessChecker : FirClassChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    @OptIn(ScopeFunctionRequiresPrewarm::class)
    override fun check(declaration: FirClass) {
        fun checkMember(member: FirCallableSymbol<*>) {
            if (member.getContainingClassSymbol() != declaration.symbol) return
            val implementation = when {
                member.origin == FirDeclarationOrigin.Delegated -> member
                member.isIntersectionOverride ->
                    member.directOverriddenSymbolsSafe().firstOrNull { !it.unwrapFakeOverrides().isAbstract }
                else -> null
            }?.executed ?: return
            val overridden = member.directOverriddenSymbolsSafe().filter {
                implementation.symbol.isWrittenInSource || it.isWrittenInSource
            }
            val declared = overridden.filter {
                it.calleeModel(context.session) == CalleeModel.NONE && !borrowsMoreThan(implementation.symbol, it)
            }
            checkMatchingOwnership(implementation, overridden, OVERRIDE_UNIQUENESS_MISMATCH, declared, declaration.source)
        }
        val scope = declaration.symbol.unsubstitutedScope()
        for (name in scope.getCallableNames()) {
            scope.processFunctionsByName(name, ::checkMember)
            scope.processPropertiesByName(name, ::checkMember)
        }
    }

    context(context: CheckerContext)
    private fun borrowsMoreThan(implementation: FirCallableSymbol<*>, overridden: FirCallableSymbol<*>): Boolean =
        !implementation.isWrittenInSource && !implementation.ownsDispatchReceiver(context.session) &&
            !overridden.ownsDispatchReceiver(context.session) && !overridden.borrowsDispatchReceiver(context.session)

    private val FirCallableSymbol<*>.isWrittenInSource: Boolean
        get() = unwrapFakeOverrides().origin == FirDeclarationOrigin.Source

    @OptIn(SymbolInternals::class)
    private val FirCallableSymbol<*>.executed: FirCallableDeclaration
        get() = unwrapFakeOverrides().fir.delegatedWrapperData?.wrapped ?: fir
}

/**
 * Checks that an `actual` declaration repeats the `@Unique`, `@Borrowed` and `@Immutable` annotations of its `expect` declaration,
 * on its value and context parameters, extension receiver and result. Callers in common code see only the `expect` signature.
 */
object ActualUniquenessChecker : FirCallableDeclarationChecker(MppCheckerKind.Platform) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirCallableDeclaration) {
        if (!declaration.isActual) return
        val expect = declaration.symbol.getSingleMatchedExpectForActualOrNull() as? FirCallableSymbol<*> ?: return
        checkMatchingOwnership(declaration, listOf(expect), ACTUAL_UNIQUENESS_MISMATCH)
    }
}

private fun retainMismatch(mismatches: @Unique @Borrowed MutableSet<FirTypeRef>, mismatch: FirTypeRef?) {
    if (mismatch != null) mismatches.add(mismatch)
}

/**
 * Reports [factory] on each type of [declaration] whose ownership annotations differ from the corresponding type of
 * one of [counterparts], and on [declaration] when its dispatch receiver annotations differ from one of theirs. When
 * [site] is set, every mismatch is reported there instead.
 */
context(context: CheckerContext, reporter: DiagnosticReporter)
private fun checkMatchingOwnership(
    declaration: FirCallableDeclaration,
    counterparts: List<FirCallableSymbol<*>>,
    factory: FailureKind,
    receiverCounterparts: List<FirCallableSymbol<*>> = counterparts,
    site: KtSourceElement? = null,
) {
    val mismatchingTypeRefs = mutableSetOf<FirTypeRef>()
    for (counterpart in counterparts) {
        fun compare(typeRef: FirTypeRef?, counterpartType: ConeKotlinType?): FirTypeRef? {
            if (typeRef == null || counterpartType == null) return null
            return if (typeRef.coneType.ownershipAnnotations != counterpartType.ownershipAnnotations) typeRef else null
        }

        val resultMismatch = compare(declaration.returnTypeRef, counterpart.resolvedReturnType)
        retainMismatch(mismatchingTypeRefs, resultMismatch)
        val receiverMismatch = compare(declaration.receiverParameter?.typeRef, counterpart.receiverParameterSymbol?.resolvedType)
        retainMismatch(mismatchingTypeRefs, receiverMismatch)
        for ((parameter, base) in declaration.contextParameters.zip(counterpart.contextParameterSymbols)) {
            retainMismatch(mismatchingTypeRefs, compare(parameter.returnTypeRef, base.resolvedReturnType))
        }
        if (declaration is FirFunction && counterpart is FirFunctionSymbol<*>) {
            val parameters = declaration.valueParameters.iterator()
            val counterpartParameters = counterpart.valueParameterSymbols.iterator()
            while (parameters.hasNext() && counterpartParameters.hasNext()) {
                val mismatch = compare(parameters.next().returnTypeRef, counterpartParameters.next().resolvedReturnType)
                retainMismatch(mismatchingTypeRefs, mismatch)
            }
        }
    }

    val session = context.session
    val dispatchReceiverOwnership = { symbol: FirCallableSymbol<*> ->
        Pair(symbol.ownsDispatchReceiver(session), symbol.borrowsDispatchReceiver(session))
    }
    if (declaration.dispatchReceiverType != null &&
        receiverCounterparts.any { dispatchReceiverOwnership(it) != dispatchReceiverOwnership(declaration.symbol) }
    ) {
        reporter.reportFailure(Failure(factory, site ?: declaration.source, AttributeCondition.Rule(factory),
            related = counterparts.mapNotNull { it.source?.let { source -> RelatedLocation("counterpart declaration", source) } }))
    }

    fun reportTypeMismatch(typeRef: FirTypeRef) {
        val source = site ?: typeRef.source?.takeUnless { it.kind is KtFakeSourceElementKind } ?: declaration.source
        reporter.reportFailure(Failure(factory, source, AttributeCondition.Rule(factory),
            related = counterparts.mapNotNull { it.source?.let { source -> RelatedLocation("counterpart declaration", source) } }))
    }
    for (typeRef in mismatchingTypeRefs) reportTypeMismatch(typeRef)
}

/**
 * Whether [this] type is annotated `@Unique`, `@Borrowed` and `@Immutable`.
 */
private val ConeKotlinType.ownershipAnnotations: Triple<Boolean, Boolean, Boolean>
    get() = Triple(attributes.uniquenessAttribute != null, attributes.locality != null, isMarkedImmutable)
