/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.KtFakeSourceElementKind
import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirCallableDeclarationChecker
import org.jetbrains.kotlin.fir.declarations.FirCallableDeclaration
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.resolve.fullyExpandedType
import org.jetbrains.kotlin.fir.types.lowerBoundIfFlexible
import org.jetbrains.kotlin.formver.common.Immutability
import org.jetbrains.kotlin.formver.locality.plugin.locality
import org.jetbrains.kotlin.formver.facts.unconvertedInitializer
import org.jetbrains.kotlin.formver.type.plugin.AssignmentTypeFactChecker
import org.jetbrains.kotlin.formver.type.plugin.CallArgumentTypeFactsMapper
import org.jetbrains.kotlin.formver.type.plugin.CallTypeFactChecker
import org.jetbrains.kotlin.formver.type.plugin.PropertyTypeFactChecker
import org.jetbrains.kotlin.formver.type.plugin.QualifiedAccessArgumentTypeFactMapper
import org.jetbrains.kotlin.formver.type.plugin.QualifiedAccessTypeFactChecker
import org.jetbrains.kotlin.formver.type.plugin.ReturnTypeFactChecker
import org.jetbrains.kotlin.formver.type.plugin.SymbolTypeFactResolver
import org.jetbrains.kotlin.formver.type.plugin.ValueParameterTypeFactChecker
import org.jetbrains.kotlin.formver.uniqueness.attribute.uniquenessAttribute
import org.jetbrains.kotlin.formver.common.reportAttributeFailure
import org.jetbrains.kotlin.name.StandardClassIds

private object ParameterImmutabilityResolver : SymbolTypeFactResolver<Immutability, FirValueParameterSymbol> {
    context(context: CheckerContext)
    override fun resolveTypeFactOf(symbol: FirValueParameterSymbol) = symbol.resolvedReturnType.declaredImmutability
}

internal val AssignmentImmutabilityChecker = AssignmentTypeFactChecker(
    kind = MppCheckerKind.Common,
    typeFactJudgment = ImmutabilityJudgment,
    expressionTypeFactResolver = ExpressionImmutabilityResolver,
    leftTypeFactResolver = ExpressionImmutabilityResolver,
    diagnosticFactory = UniquenessErrors.IMMUTABILITY_MISMATCH,
)

internal val CallImmutabilityChecker = CallTypeFactChecker(
    kind = MppCheckerKind.Common,
    typeFactJudgment = ImmutabilityJudgment,
    expressionTypeFactResolver = ExpressionImmutabilityResolver,
    callArgumentTypeFactsMapper = CallArgumentTypeFactsMapper(ParameterImmutabilityResolver, { null }),
    argumentDiagnosticFactory = UniquenessErrors.IMMUTABILITY_MISMATCH,
    contextDiagnosticFactory = UniquenessErrors.CONTEXT_IMMUTABILITY_MISMATCH,
)

internal val PropertyImmutabilityChecker = PropertyTypeFactChecker(
    kind = MppCheckerKind.Common,
    typeFactJudgment = ImmutabilityJudgment,
    expressionTypeFactResolver = ExpressionImmutabilityResolver,
    variableTypeFactResolver = { symbol -> symbol.resolveImmutability() },
    diagnosticFactory = UniquenessErrors.IMMUTABILITY_MISMATCH,
)

internal val QualifiedAccessImmutabilityChecker = QualifiedAccessTypeFactChecker(
    kind = MppCheckerKind.Common,
    typeFactJudgment = ImmutabilityJudgment,
    expressionTypeFactResolver = ExpressionImmutabilityResolver,
    qualifiedAccessArgumentTypeFactMapper = QualifiedAccessArgumentTypeFactMapper(
        { symbol -> symbol.resolvedType.declaredImmutability },
        { symbol -> symbol.resolvedReturnType.declaredImmutability },
    ),
    receiverDiagnosticFactory = UniquenessErrors.IMMUTABILITY_MISMATCH,
    contextArgumentDiagnosticFactory = UniquenessErrors.CONTEXT_IMMUTABILITY_MISMATCH,
)

internal val ReturnImmutabilityChecker = ReturnTypeFactChecker(
    kind = MppCheckerKind.Common,
    typeFactJudgment = ImmutabilityJudgment,
    expressionTypeFactResolver = ExpressionImmutabilityResolver,
    returnResultTypeFactResolver = { expression -> expression.target.labeledElement.returnTypeRef.coneType.declaredImmutability },
    diagnosticFactory = UniquenessErrors.IMMUTABILITY_MISMATCH,
)

internal val ValueParameterImmutabilityChecker = ValueParameterTypeFactChecker(
    kind = MppCheckerKind.Common,
    typeFactJudgment = ImmutabilityJudgment,
    expressionTypeFactResolver = ExpressionImmutabilityResolver,
    parameterDeclaredTypeFactResolver = ParameterImmutabilityResolver,
    diagnosticFactory = UniquenessErrors.IMMUTABILITY_MISMATCH,
)

private val immutableClassIds =
    setOf(StandardClassIds.Collection, StandardClassIds.List, StandardClassIds.Set, StandardClassIds.Map)

/**
 * Checks that a declaration whose type is written `@Immutable` holds a read-only collection, is not also owned or
 * borrowed, and gets its value only at places the immutability checkers see.
 */
internal object ImmutableDeclarationChecker : FirCallableDeclarationChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirCallableDeclaration) {
        if (declaration.source?.kind is KtFakeSourceElementKind) return
        val unseenValue = (declaration as? FirProperty)?.unconvertedInitializer != null ||
                (declaration.symbol as? FirValueParameterSymbol)?.containingDeclarationSymbol is FirAnonymousFunctionSymbol
        for (typeRef in listOfNotNull(declaration.returnTypeRef, declaration.receiverParameter?.typeRef)) {
            val source = typeRef.source?.takeUnless { it.kind is KtFakeSourceElementKind } ?: continue
            val type = typeRef.coneType
            if (!type.isMarkedImmutable) continue
            val unseen = unseenValue || typeRef !== declaration.returnTypeRef && declaration.symbol is FirAnonymousFunctionSymbol
            if (unseen || !type.isReadOnlyCollection() || type.isOwnedOrBorrowed)
                reporter.reportAttributeFailure(source, UniquenessErrors.INVALID_IMMUTABLE_DECLARATION)
        }
    }

    private val ConeKotlinType.isOwnedOrBorrowed: Boolean
        get() = attributes.uniquenessAttribute != null || attributes.locality != null

    context(context: CheckerContext)
    private fun ConeKotlinType.isReadOnlyCollection(): Boolean = fullyExpandedType().lowerBoundIfFlexible().classId in immutableClassIds
}
