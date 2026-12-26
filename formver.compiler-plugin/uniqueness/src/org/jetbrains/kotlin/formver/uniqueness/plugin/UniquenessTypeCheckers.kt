/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.formver.common.*
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.formver.type.plugin.ExpressionTypeFactResolver
import org.jetbrains.kotlin.formver.type.plugin.SymbolTypeFactResolver
import org.jetbrains.kotlin.formver.type.plugin.AssignmentTypeFactChecker
import org.jetbrains.kotlin.formver.type.plugin.CallTypeFactChecker
import org.jetbrains.kotlin.formver.type.plugin.PropertyTypeFactChecker
import org.jetbrains.kotlin.formver.type.plugin.QualifiedAccessTypeFactChecker
import org.jetbrains.kotlin.formver.type.plugin.ReturnTypeFactChecker
import org.jetbrains.kotlin.formver.type.plugin.ThrowTypeFactChecker
import org.jetbrains.kotlin.formver.type.plugin.TypeFactMismatchExplainer
import org.jetbrains.kotlin.formver.type.plugin.ValueParameterTypeFactChecker
import org.jetbrains.kotlin.formver.type.plugin.removeCast
import org.jetbrains.kotlin.formver.type.plugin.unwrapResolvedExpression

/**
 * The uniqueness an assignment or initializer requires of the value written to a variable. An inferred local accepts
 * any value, and is weakened to what it holds.
 */
private object WrittenVariableUniquenessResolver : SymbolTypeFactResolver<Uniqueness, FirVariableSymbol<*>> {
    context(context: CheckerContext)
    override fun resolveTypeFactOf(symbol: FirVariableSymbol<*>): Uniqueness =
        if (symbol.hasInferredUniqueness) Uniqueness.Shared else symbol.resolveUniqueness()
}

private object AssignmentTargetUniquenessResolver : ExpressionTypeFactResolver<Uniqueness> {
    context(context: CheckerContext)
    override fun resolveTypeFactOf(expression: FirExpression): Uniqueness {
        return when {
            expression.wholeInferredLocal() != null -> Uniqueness.Shared
            expression.storesOnlyUnique(context.session) -> Uniqueness.Unique
            else -> expression.resolveUniqueness()
        }
    }
}

internal val AssignmentUniquenessChecker = AssignmentTypeFactChecker(
    kind = MppCheckerKind.Common,
    typeFactJudgment = UniquenessJudgment,
    expressionTypeFactResolver = ExpressionUniquenessResolver,
    leftTypeFactResolver = AssignmentTargetUniquenessResolver,
    diagnosticFactory = UniquenessErrors.UNIQUENESS_MISMATCH,
    mismatchExplainer = SharedConstructionExplainer,
)

internal val CallUniquenessChecker = CallTypeFactChecker(
    kind = MppCheckerKind.Common,
    typeFactJudgment = UniquenessJudgment,
    expressionTypeFactResolver = ExpressionUniquenessResolver,
    callArgumentTypeFactsMapper = CallArgumentUniquenessesMapper,
    argumentDiagnosticFactory = UniquenessErrors.UNIQUENESS_MISMATCH,
    contextDiagnosticFactory = UniquenessErrors.CONTEXT_UNIQUENESS_MISMATCH,
    mismatchExplainer = SharedConstructionExplainer,
)

internal val PropertyUniquenessChecker = PropertyTypeFactChecker(
    kind = MppCheckerKind.Common,
    typeFactJudgment = UniquenessJudgment,
    expressionTypeFactResolver = ExpressionUniquenessResolver,
    variableTypeFactResolver = WrittenVariableUniquenessResolver,
    diagnosticFactory = UniquenessErrors.UNIQUENESS_MISMATCH,
    mismatchExplainer = SharedConstructionExplainer,
)

internal val QualifiedAccessUniquenessChecker = QualifiedAccessTypeFactChecker(
    kind = MppCheckerKind.Common,
    typeFactJudgment = UniquenessJudgment,
    expressionTypeFactResolver = ExpressionUniquenessResolver,
    qualifiedAccessArgumentTypeFactMapper = QualifiedAccessArgumentUniquenessMapper,
    receiverDiagnosticFactory = UniquenessErrors.UNIQUENESS_MISMATCH,
    contextArgumentDiagnosticFactory = UniquenessErrors.CONTEXT_UNIQUENESS_MISMATCH,
    mismatchExplainer = SharedConstructionExplainer,
)

internal val ReturnUniquenessChecker = ReturnTypeFactChecker(
    kind = MppCheckerKind.Common,
    typeFactJudgment = UniquenessJudgment,
    expressionTypeFactResolver = ExpressionUniquenessResolver,
    returnResultTypeFactResolver = { expression -> expression.resolveResultUniqueness() },
    diagnosticFactory = UniquenessErrors.UNIQUENESS_MISMATCH,
    mismatchExplainer = SharedConstructionExplainer,
)

internal val ThrowUniquenessChecker = ThrowTypeFactChecker(
    kind = MppCheckerKind.Common,
    typeFactJudgment = UniquenessJudgment,
    expressionTypeFactResolver = ExpressionUniquenessResolver,
    throwExceptionTypeFactResolver = { Uniqueness.Shared },
    diagnosticFactory = UniquenessErrors.UNIQUENESS_MISMATCH,
)

internal val ValueParameterUniquenessChecker = ValueParameterTypeFactChecker(
    kind = MppCheckerKind.Common,
    typeFactJudgment = UniquenessJudgment,
    expressionTypeFactResolver = ExpressionUniquenessResolver,
    parameterDeclaredTypeFactResolver = ParameterUniquenessResolver,
    diagnosticFactory = UniquenessErrors.UNIQUENESS_MISMATCH,
    mismatchExplainer = SharedConstructionExplainer,
)

/**
 * Explains a uniqueness mismatch at a constructor call whose class lets the object under construction escape.
 */
private object SharedConstructionExplainer : TypeFactMismatchExplainer<Uniqueness> {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun reportExplained(
        source: KtSourceElement?,
        position: FactPosition,
        expression: FirExpression,
        requiredTypeFact: Uniqueness,
        actualTypeFact: Uniqueness,
    ): Boolean {
        if (requiredTypeFact != Uniqueness.Unique) return false
        val call = expression.unwrapResolvedExpression().removeCast() as? FirFunctionCall ?: return false
        val constructor = call.calleeReference.symbol as? FirConstructorSymbol ?: return false
        val escape = constructor.resolveConstructionEscape(context.session) ?: return false
        reporter.reportFailure(constructionFailure(source, position, escape))
        return true
    }
}
