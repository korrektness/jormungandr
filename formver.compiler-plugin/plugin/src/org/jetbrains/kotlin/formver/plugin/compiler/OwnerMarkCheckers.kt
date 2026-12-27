/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirCallableDeclarationChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirRegularClassChecker
import org.jetbrains.kotlin.fir.analysis.checkers.expression.FirCallableReferenceAccessChecker
import org.jetbrains.kotlin.fir.analysis.checkers.expression.FirVariableAssignmentChecker
import org.jetbrains.kotlin.fir.declarations.FirCallableDeclaration
import org.jetbrains.kotlin.fir.declarations.FirRegularClass
import org.jetbrains.kotlin.fir.declarations.utils.hasBackingField
import org.jetbrains.kotlin.fir.declarations.utils.isData
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.declarations.utils.isInlineOrValue
import org.jetbrains.kotlin.fir.declarations.utils.isInner
import org.jetbrains.kotlin.fir.declarations.utils.isLateInit
import org.jetbrains.kotlin.fir.declarations.utils.isOverride
import org.jetbrains.kotlin.fir.expressions.FirCallableReferenceAccess
import org.jetbrains.kotlin.fir.expressions.FirVariableAssignment
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.isMarkedNullable
import org.jetbrains.kotlin.formver.common.Failure
import org.jetbrains.kotlin.formver.common.FailureKind
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.OwnerMarkRule
import org.jetbrains.kotlin.formver.common.reportFailure
import org.jetbrains.kotlin.formver.core.conversion.constructionUsesThis
import org.jetbrains.kotlin.formver.core.conversion.superclassUsesThis
import org.jetbrains.kotlin.formver.core.conversion.synchronizesThreads
import org.jetbrains.kotlin.formver.core.isManual
import org.jetbrains.kotlin.formver.locality.plugin.ownsDispatchReceiver
import org.jetbrains.kotlin.formver.uniqueness.plugin.Uniqueness
import org.jetbrains.kotlin.formver.uniqueness.plugin.constructsAlwaysShared
import org.jetbrains.kotlin.formver.uniqueness.plugin.declaredProperties
import org.jetbrains.kotlin.formver.uniqueness.plugin.isAlwaysShared
import org.jetbrains.kotlin.formver.uniqueness.plugin.isArrayType
import org.jetbrains.kotlin.formver.uniqueness.plugin.isGuaranteedDefault
import org.jetbrains.kotlin.formver.uniqueness.plugin.isMarked
import org.jetbrains.kotlin.formver.uniqueness.plugin.isOwnerMark
import org.jetbrains.kotlin.formver.uniqueness.plugin.isOwnerToken
import org.jetbrains.kotlin.formver.uniqueness.plugin.isOwnerTokenType
import org.jetbrains.kotlin.formver.uniqueness.plugin.isTokenSlot
import org.jetbrains.kotlin.formver.uniqueness.plugin.scopeUniqueness
import org.jetbrains.kotlin.name.StandardClassIds

context(context: CheckerContext, reporter: DiagnosticReporter)
private fun reportOwnerMark(source: KtSourceElement?, rule: OwnerMarkRule, subject: FirBasedSymbol<*>) =
    reporter.reportFailure(Failure(FailureKind.INVALID_OWNER_MARK, source, KotlinCondition.OwnerMark(rule, subject)))

/** Checks the shape of token classes and of classes with an owner mark or a token slot; see "Owner marks" in SPECIFICATIONS.md. */
internal object OwnerMarkClassChecker : FirRegularClassChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirRegularClass) {
        val session = context.session
        val symbol = declaration.symbol
        fun report(rule: OwnerMarkRule) = reportOwnerMark(declaration.source, rule, symbol)
        if (symbol.isOwnerToken(session) && (symbol.classKind != ClassKind.CLASS || symbol.isInlineOrValue)) report(OwnerMarkRule.TOKEN_CLASS)
        val marks = symbol.declaredProperties.filter { it.isOwnerMark(session) }
        for (mark in marks) {
            if (symbol.classKind != ClassKind.CLASS) reportOwnerMark(mark.source, OwnerMarkRule.MARK_PLACEMENT, mark)
            else if (!mark.canBeOwnerMark(session)) reportOwnerMark(mark.source, OwnerMarkRule.MARK_DECLARATION, mark)
        }
        val slots = symbol.declaredProperties.filter { it.isTokenSlot(session) }
        if (!symbol.isAlwaysShared(session)) {
            slots.filter { it.isManual(session) }.forEach { reportOwnerMark(it.source, OwnerMarkRule.SLOT_DECLARATION, it) }
            return
        }
        if (marks.size > 1) report(OwnerMarkRule.SEVERAL_MARKS)
        if (slots.size > 1) report(OwnerMarkRule.SEVERAL_SLOTS)
        slots.filterNot { !it.resolvedReturnType.isMarkedNullable && it.isPlainStorage(session) }
            .forEach { reportOwnerMark(it.source, OwnerMarkRule.SLOT_DECLARATION, it) }
        val plainClass = symbol.isFinal && !symbol.isInner && !symbol.isData && !symbol.isInlineOrValue && !symbol.classId.isLocal
        if (!plainClass || symbol.isManual(session)) report(OwnerMarkRule.CLASS)
        if (marks.isNotEmpty() && symbol.hasSuperclass(session) || symbol.superclassUsesThis(session)) report(OwnerMarkRule.SUPERCLASS)
        else if (symbol.constructionUsesThis(session)) report(OwnerMarkRule.CONSTRUCTION)
        if (marks.isNotEmpty()) symbol.declaredProperties.filterNot { it in marks || it in slots || it.isMarkedStorage(session) }
            .forEach { reportOwnerMark(it.source, OwnerMarkRule.STORAGE, it) }
    }

    private fun FirRegularClassSymbol.hasSuperclass(session: FirSession): Boolean = resolvedSuperTypes.any { type ->
        val parent = type.toRegularClassSymbol(session)
        parent == null || parent.classKind != ClassKind.INTERFACE && parent.classId != StandardClassIds.Any
    }

    private fun FirPropertySymbol.canBeOwnerMark(session: FirSession): Boolean =
        isPlainStorage(session) && resolvedReturnType.isOwnerTokenType(session) && resolvedReturnType.scopeUniqueness != Uniqueness.Unique

    /** Whether [this] property may stand in a class with an owner mark: no write to it escapes the checks. */
    @OptIn(SymbolInternals::class)
    private fun FirPropertySymbol.isMarkedStorage(session: FirSession): Boolean {
        if (!fir.hasBackingField && !hasDelegate) return true
        val nullableHeldArray = resolvedReturnType.let { it.isArrayType && it.isMarkedNullable && it.scopeUniqueness == Uniqueness.Unique }
        return isPlainStorage(session) && !nullableHeldArray
    }

    private fun FirPropertySymbol.isPlainStorage(session: FirSession): Boolean =
        isGuaranteedDefault(session) && !isManual(session) && !isOverride && !resolvedStatus.isLateInit && !synchronizesThreads(session)
}

/** Rejects an owner mark outside a named class: at top level or in an anonymous object. */
internal object OwnerMarkPlacementChecker : FirCallableDeclarationChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirCallableDeclaration) {
        val property = declaration.symbol as? FirPropertySymbol ?: return
        if (property.getContainingClassSymbol() !is FirRegularClassSymbol && property.isOwnerMark(context.session))
            reportOwnerMark(declaration.source, OwnerMarkRule.MARK_PLACEMENT, property)
    }
}

/** Rejects each assignment to an owner mark, which has the value that its declaration gives it. */
internal object OwnerMarkAssignmentChecker : FirVariableAssignmentChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(expression: FirVariableAssignment) {
        val property = expression.lValue.toResolvedCallableSymbol(context.session) as? FirPropertySymbol ?: return
        if (property.isOwnerMark(context.session)) reportOwnerMark(expression.source, OwnerMarkRule.MARK_ASSIGNMENT, property)
    }
}

/** Rejects a reference to a constructor whose objects need a check where they are created. */
internal object AlwaysSharedConstructorReferenceChecker : FirCallableReferenceAccessChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(expression: FirCallableReferenceAccess) {
        val constructor = expression.toResolvedCallableSymbol() as? FirConstructorSymbol ?: return
        if (!constructor.constructsAlwaysShared(context.session)) return
        val owner = constructor.resolvedReturnType.toRegularClassSymbol(context.session) ?: return
        reportOwnerMark(expression.source, OwnerMarkRule.CONSTRUCTOR_REFERENCE, owner)
    }
}

/** Rejects each declaration that would own an object of a class with an owner mark or a token slot. */
internal object AlwaysSharedDeclarationChecker : FirCallableDeclarationChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirCallableDeclaration) {
        val session = context.session
        for (type in listOfNotNull(declaration.returnTypeRef, declaration.receiverParameter?.typeRef)) {
            if (type.coneType.scopeUniqueness != Uniqueness.Unique) continue
            val owned = type.coneType.toRegularClassSymbol(session) ?: continue
            if (owned.isAlwaysShared(session)) reportOwnerMark(type.source ?: declaration.source, OwnerMarkRule.UNIQUE_OBJECT, owned)
        }
        val container = declaration.symbol.getContainingClassSymbol() as? FirRegularClassSymbol ?: return
        if (declaration.symbol !is FirConstructorSymbol && container.isAlwaysShared(session) && declaration.symbol.ownsDispatchReceiver(session))
            reportOwnerMark(declaration.source, OwnerMarkRule.UNIQUE_OBJECT, container)
    }
}
