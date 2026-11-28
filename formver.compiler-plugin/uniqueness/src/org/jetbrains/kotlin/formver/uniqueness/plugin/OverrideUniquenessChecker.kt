/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.formver.common.externalSpecificationSymbol
import org.jetbrains.kotlin.KtFakeSourceElementKind
import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.formver.common.*
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirCallableDeclarationChecker
import org.jetbrains.kotlin.fir.analysis.checkers.directOverriddenSymbolsSafe
import org.jetbrains.kotlin.fir.declarations.FirCallableDeclaration
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.getSingleMatchedExpectForActualOrNull
import org.jetbrains.kotlin.fir.declarations.utils.isActual
import org.jetbrains.kotlin.fir.declarations.utils.isOverride
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.FirTypeRef
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.formver.locality.plugin.borrowsDispatchReceiver
import org.jetbrains.kotlin.formver.locality.plugin.locality
import org.jetbrains.kotlin.formver.locality.plugin.ownsDispatchReceiver
import org.jetbrains.kotlin.formver.plugin.Borrowed
import org.jetbrains.kotlin.formver.plugin.Unique
import org.jetbrains.kotlin.formver.uniqueness.attribute.uniquenessAttribute
import org.jetbrains.kotlin.formver.uniqueness.plugin.UniquenessErrors.ACTUAL_UNIQUENESS_MISMATCH
import org.jetbrains.kotlin.formver.uniqueness.plugin.UniquenessErrors.OVERRIDE_UNIQUENESS_MISMATCH

/**
 * Checks that an override repeats the `@Unique` and `@Borrowed` annotations of every declaration it directly overrides,
 * on its value parameters, extension receiver and result, and on the function itself for its dispatch receiver. The
 * dispatch receiver is not compared with a declaration bound by an external specification.
 */
object OverrideUniquenessChecker : FirCallableDeclarationChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirCallableDeclaration) {
        if (!declaration.isOverride) return
        val overridden = declaration.symbol.directOverriddenSymbolsSafe()
        val declared = overridden.filter {
            it.unwrapFakeOverrides().let { symbol -> symbol.externalSpecificationSymbol(context.session) == symbol }
        }
        checkMatchingOwnership(declaration, overridden, OVERRIDE_UNIQUENESS_MISMATCH, receiverCounterparts = declared)
    }
}

/**
 * Checks that an `actual` declaration repeats the `@Unique` and `@Borrowed` annotations of its `expect` declaration,
 * on its value parameters, extension receiver and result. Callers in common code see only the `expect` signature.
 */
object ActualUniquenessChecker : FirCallableDeclarationChecker(MppCheckerKind.Platform) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirCallableDeclaration) {
        if (!declaration.isActual) return
        val expect = declaration.symbol.getSingleMatchedExpectForActualOrNull() as? FirCallableSymbol<*> ?: return
        checkMatchingOwnership(declaration, listOf(expect), ACTUAL_UNIQUENESS_MISMATCH)
    }
}

internal class MismatchNode(val ref: FirTypeRef, val next: MismatchNode?) {
    fun inEncounterOrder(): MismatchNode? {
        var current: MismatchNode? = this
        var reversed: MismatchNode? = null
        while (current != null) {
            reversed = MismatchNode(current.ref, reversed)
            current = current.next
        }
        return reversed
    }
}

private fun prependMismatch(head: MismatchNode?, mismatch: FirTypeRef): MismatchNode? {
    var current = head
    while (current != null) {
        if (mismatch == current.ref) return head
        current = current.next
    }
    return MismatchNode(mismatch, head)
}

internal fun retainMismatch(
    prefix: @Unique @Borrowed MutableSet<FirTypeRef>,
    overflow: MismatchNode?,
    mismatch: FirTypeRef?,
): MismatchNode? {
    if (mismatch == null) return overflow
    if (prefix.size < Int.MAX_VALUE) {
        prefix.add(mismatch)
        return overflow
    }
    return if (prefix.contains(mismatch)) overflow else prependMismatch(overflow, mismatch)
}

/**
 * Reports [factory] on each type of [declaration] whose ownership annotations differ from the corresponding type of
 * one of [counterparts], and on [declaration] when its dispatch receiver annotations differ from one of theirs.
 */
context(context: CheckerContext, reporter: DiagnosticReporter)
private fun checkMatchingOwnership(
    declaration: FirCallableDeclaration,
    counterparts: List<FirCallableSymbol<*>>,
    factory: FailureKind,
    receiverCounterparts: List<FirCallableSymbol<*>> = counterparts,
) {
    val prefix = mutableSetOf<FirTypeRef>()
    var overflow: MismatchNode? = null
    for (counterpart in counterparts) {
        fun compare(typeRef: FirTypeRef?, counterpartType: ConeKotlinType?): FirTypeRef? {
            if (typeRef == null || counterpartType == null) return null
            return if (typeRef.coneType.ownershipAnnotations != counterpartType.ownershipAnnotations) typeRef else null
        }

        val resultMismatch = compare(declaration.returnTypeRef, counterpart.resolvedReturnType)
        overflow = retainMismatch(prefix, overflow, resultMismatch)
        val receiverMismatch = compare(declaration.receiverParameter?.typeRef, counterpart.receiverParameterSymbol?.resolvedType)
        overflow = retainMismatch(prefix, overflow, receiverMismatch)
        if (declaration is FirFunction && counterpart is FirFunctionSymbol<*>) {
            val parameters = declaration.valueParameters.iterator()
            val counterpartParameters = counterpart.valueParameterSymbols.iterator()
            while (parameters.hasNext() && counterpartParameters.hasNext()) {
                val mismatch = compare(parameters.next().returnTypeRef, counterpartParameters.next().resolvedReturnType)
                overflow = retainMismatch(prefix, overflow, mismatch)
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
        reporter.reportFailure(Failure(factory, declaration.source, AttributeCondition.Rule(factory),
            related = counterparts.mapNotNull { it.source?.let { source -> RelatedLocation("counterpart declaration", source) } }))
    }

    fun reportTypeMismatch(typeRef: FirTypeRef) {
        val source = typeRef.source?.takeUnless { it.kind is KtFakeSourceElementKind } ?: declaration.source
        reporter.reportFailure(Failure(factory, source, AttributeCondition.Rule(factory),
            related = counterparts.mapNotNull { it.source?.let { source -> RelatedLocation("counterpart declaration", source) } }))
    }
    for (typeRef in prefix) reportTypeMismatch(typeRef)
    var nextMismatch = overflow?.inEncounterOrder()
    while (nextMismatch != null) {
        reportTypeMismatch(nextMismatch.ref)
        nextMismatch = nextMismatch.next
    }
}

/**
 * Whether [this] type is annotated `@Unique`, and whether it is annotated `@Borrowed`.
 */
private val ConeKotlinType.ownershipAnnotations: Pair<Boolean, Boolean>
    get() = Pair(attributes.uniquenessAttribute != null, attributes.locality != null)
