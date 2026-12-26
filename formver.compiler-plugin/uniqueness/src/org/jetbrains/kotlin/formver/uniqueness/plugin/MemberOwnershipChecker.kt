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
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirClassLikeChecker
import org.jetbrains.kotlin.fir.declarations.FirCallableDeclaration
import org.jetbrains.kotlin.fir.declarations.FirClass
import org.jetbrains.kotlin.fir.declarations.FirClassLikeDeclaration
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.utils.isActual
import org.jetbrains.kotlin.fir.declarations.utils.isOverride
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.FirTypeRef
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.type
import org.jetbrains.kotlin.formver.locality.plugin.Implementation
import org.jetbrains.kotlin.formver.locality.plugin.MemberPair
import org.jetbrains.kotlin.formver.locality.plugin.pairsAsMember
import org.jetbrains.kotlin.formver.locality.plugin.borrowsDispatchReceiver
import org.jetbrains.kotlin.formver.locality.plugin.locality
import org.jetbrains.kotlin.formver.locality.plugin.matchedExpectClass
import org.jetbrains.kotlin.formver.locality.plugin.memberPairs
import org.jetbrains.kotlin.formver.locality.plugin.ownsDispatchReceiver
import org.jetbrains.kotlin.formver.locality.plugin.suppliedClass
import org.jetbrains.kotlin.formver.plugin.Borrowed
import org.jetbrains.kotlin.formver.plugin.Unique
import org.jetbrains.kotlin.formver.uniqueness.attribute.uniquenessAttribute
import org.jetbrains.kotlin.formver.uniqueness.plugin.UniquenessErrors.ACTUAL_UNIQUENESS_MISMATCH
import org.jetbrains.kotlin.formver.uniqueness.plugin.UniquenessErrors.OVERRIDE_UNIQUENESS_MISMATCH

/**
 * Checks the member pairs of a member that a class declares: the declaration has the `@Unique`, `@Borrowed` and `@Immutable`
 * annotations of each declaration that a caller can name for it. A mismatch is reported on the type that differs.
 */
object WrittenMemberOwnershipChecker : FirCallableDeclarationChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirCallableDeclaration) {
        if (!declaration.isOverride) return
        val reported = mutableSetOf<KtSourceElement?>()
        for (pair in declaration.symbol.pairsAsMember()) {
            if (!pair.isExpect) checkMatchingOwnership(pair, OVERRIDE_UNIQUENESS_MISMATCH, declaration.source, reported)
        }
    }
}

/**
 * Checks the member pairs of the members that a class does not declare, as [WrittenMemberOwnershipChecker] checks the
 * others: those that it inherits for another supertype, forwards with `by` or has generated. A mismatch is reported on the
 * class.
 */
object MemberOwnershipChecker : FirClassChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirClass) {
        val reported = mutableSetOf<KtSourceElement?>()
        for (pair in declaration.symbol.memberPairs(expect = null)) {
            if (pair.implementation !is Implementation.Written) {
                checkMatchingOwnership(pair, OVERRIDE_UNIQUENESS_MISMATCH, declaration.source, reported)
            }
        }
    }
}

/**
 * Checks an `actual` declaration against its `expect` declaration, as [WrittenMemberOwnershipChecker] checks overrides.
 * Callers in common code see only the `expect` signature.
 */
object ActualOwnershipChecker : FirCallableDeclarationChecker(MppCheckerKind.Platform) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirCallableDeclaration) {
        if (!declaration.isActual) return
        val reported = mutableSetOf<KtSourceElement?>()
        for (pair in declaration.symbol.pairsAsMember()) {
            if (pair.isExpect) checkMatchingOwnership(pair, ACTUAL_UNIQUENESS_MISMATCH, declaration.source, reported)
        }
    }
}

/**
 * Checks the members that an `actual` class supplies without declaring them, and every member that the class of an
 * `actual typealias` supplies, against the members of the `expect` class. A mismatch is reported on the class or type alias.
 */
object ActualMemberOwnershipChecker : FirClassLikeChecker(MppCheckerKind.Platform) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirClassLikeDeclaration) {
        val expect = declaration.symbol.matchedExpectClass() ?: return
        val supplied = declaration.symbol.suppliedClass() ?: return
        val throughAlias = declaration !is FirClass
        val reported = mutableSetOf<KtSourceElement?>()
        for (pair in supplied.memberPairs(expect)) {
            if (pair.isExpect && (throughAlias || pair.implementation !is Implementation.Written)) {
                checkMatchingOwnership(pair, ACTUAL_UNIQUENESS_MISMATCH, declaration.source, reported, throughAlias)
            }
        }
    }
}

private fun retainMismatch(mismatches: @Unique @Borrowed MutableSet<FirTypeRef>, mismatch: FirTypeRef?) {
    if (mismatch != null) mismatches.add(mismatch)
}

/**
 * Reports [factory] for each type of the implementation of [pair] whose ownership annotations differ from the corresponding
 * type of its promise, at any depth of the type, and for dispatch receiver annotations that differ. A class that declares
 * the implementation gets each report on the differing type; otherwise, and for a type alias ([throughAlias]), every report
 * is at [site]. A place in [reported] is not reported again.
 *
 * Nothing is compared for library code, for an implementation that overrides the promise where it is declared, for a
 * member that the class inherits whole from one superclass, or for a member without code. The dispatch receiver is not compared with a promise bound by an external specification, and a
 * library implementation that only borrows its receiver may implement a promise without annotations for its receiver.
 */
context(context: CheckerContext, reporter: DiagnosticReporter)
@OptIn(SymbolInternals::class)
private fun checkMatchingOwnership(
    pair: MemberPair, factory: FailureKind, site: KtSourceElement?, reported: MutableSet<KtSourceElement?>, throughAlias: Boolean = false,
) {
    val implementation = pair.implementation
    if (implementation is Implementation.Abstract || pair.isLibraryCode || pair.isOverriddenWhereDeclared) return
    if (!pair.isIntroducedByOwner) return
    val counterpart = pair.promiseInSupertype
    val declaration = implementation.described.fir
    if (declaration.symbol == pair.promise || implementation.symbol == pair.promise) return
    val session = context.session
    val writtenAt = declaration.source.takeIf { implementation is Implementation.Written && !throughAlias }
    fun report(source: KtSourceElement?) {
        if (reported.add(source)) reporter.reportFailure(Failure(factory, source, AttributeCondition.Rule(factory),
            related = listOfNotNull(counterpart.source?.let { RelatedLocation("counterpart declaration", it) })))
    }

    val mismatchingTypeRefs = mutableSetOf<FirTypeRef>()
    fun compare(typeRef: FirTypeRef?, counterpartType: ConeKotlinType?) {
        if (typeRef == null || counterpartType == null) return
        retainMismatch(mismatchingTypeRefs, typeRef.takeIf { it.coneType.ownershipAnnotations() != counterpartType.ownershipAnnotations() })
    }
    compare(declaration.returnTypeRef, counterpart.resolvedReturnType)
    compare(declaration.receiverParameter?.typeRef, counterpart.receiverParameterSymbol?.resolvedType)
    for ((parameter, base) in declaration.contextParameters.zip(counterpart.contextParameterSymbols)) {
        compare(parameter.returnTypeRef, base.resolvedReturnType)
    }
    if (declaration is FirFunction && counterpart is FirFunctionSymbol<*>) {
        for ((parameter, base) in declaration.valueParameters.zip(counterpart.valueParameterSymbols)) {
            compare(parameter.returnTypeRef, base.resolvedReturnType)
        }
    }

    fun receiverOwnership(symbol: FirCallableSymbol<*>) = Pair(symbol.ownsDispatchReceiver(session), symbol.borrowsDispatchReceiver(session))
    val borrowsMore = !implementation.isInSources && !declaration.symbol.ownsDispatchReceiver(session) &&
        !counterpart.ownsDispatchReceiver(session) && !counterpart.borrowsDispatchReceiver(session)
    val comparesReceiver = declaration.dispatchReceiverType != null && counterpart.calleeModel(session) == CalleeModel.NONE && !borrowsMore
    if (comparesReceiver && receiverOwnership(counterpart) != receiverOwnership(declaration.symbol)) report(writtenAt ?: site)
    for (typeRef in mismatchingTypeRefs) {
        report(if (writtenAt == null) site else typeRef.source?.takeUnless { it.kind is KtFakeSourceElementKind } ?: writtenAt)
    }
}

/**
 * The `@Unique`, `@Borrowed` and `@Immutable` annotations of [this] type and of the types inside it, each by the path of
 * type argument positions that leads to it. A type without annotations has no entry.
 */
private fun ConeKotlinType.ownershipAnnotations(): Map<List<Int>, Triple<Boolean, Boolean, Boolean>> {
    val annotations = mutableMapOf<List<Int>, Triple<Boolean, Boolean, Boolean>>()
    fun collect(type: ConeKotlinType, path: List<Int>) {
        val own = Triple(type.attributes.uniquenessAttribute != null, type.attributes.locality != null, type.isMarkedImmutable)
        if (own != Triple(false, false, false)) annotations[path] = own
        type.typeArguments.forEachIndexed { index, argument -> argument.type?.let { collect(it, path + index) } }
    }
    collect(this, emptyList())
    return annotations
}
