/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.locality.plugin

import org.jetbrains.kotlin.KtOffsetsOnlySourceElement
import org.jetbrains.kotlin.diagnostics.DiagnosticContext
import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.diagnostics.KtDiagnostic
import org.jetbrains.kotlin.diagnostics.PendingDiagnosticReporter
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.expression.FirFunctionCallChecker
import org.jetbrains.kotlin.fir.analysis.diagnostics.FirErrors
import org.jetbrains.kotlin.fir.expressions.FirAnonymousFunctionExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.fir.expressions.unwrapArgument
import org.jetbrains.kotlin.fir.references.toResolvedCallableSymbol
import org.jetbrains.kotlin.formver.readonly.plugin.proofBlockFunctionIds

/** Suppresses Kotlin's discarded-value warnings in resolved proof blocks, whose expressions SnaKt reads. */
internal object ProofBlockUnusedExpressionChecker : FirFunctionCallChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(expression: FirFunctionCall) {
        val callee = expression.calleeReference.toResolvedCallableSymbol(discardErrorReference = true) ?: return
        if (callee.callableId !in proofBlockFunctionIds) return
        val argument = expression.resolvedArgumentMapping?.entries?.singleOrNull { it.value.name.asString() == "body" }?.key
        val lambda = argument?.unwrapArgument() as? FirAnonymousFunctionExpression ?: return
        val body = lambda.anonymousFunction.body?.source ?: return
        val pending = reporter as? PendingDiagnosticReporter ?: return
        pending.checkAndCommitReportsOn(
            KtOffsetsOnlySourceElement(body.startOffset, body.endOffset),
            object : DiagnosticContext by context {
                override fun isDiagnosticSuppressed(diagnostic: KtDiagnostic): Boolean =
                    diagnostic.factory == FirErrors.UNUSED_EXPRESSION ||
                            diagnostic.factory == FirErrors.RETURN_VALUE_NOT_USED ||
                            diagnostic.factory == FirErrors.RETURN_VALUE_NOT_USED_COERCION
            },
            commitEverything = false,
        )
    }
}
