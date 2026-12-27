/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirNamedFunctionChecker
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.utils.isInline
import org.jetbrains.kotlin.fir.declarations.utils.isOperator
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.isUnit
import org.jetbrains.kotlin.formver.common.Failure
import org.jetbrains.kotlin.formver.common.FailureKind
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.LemmaRule
import org.jetbrains.kotlin.formver.common.reportFailure
import org.jetbrains.kotlin.formver.core.conversion.isOpenOrOverride
import org.jetbrains.kotlin.formver.core.isLemma
import org.jetbrains.kotlin.formver.core.isPure

/** Rejects a `@Lemma` declaration whose calls cannot all be resolved, checked and removed. */
internal object LemmaDeclarationChecker : FirNamedFunctionChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirNamedFunction) {
        val symbol = declaration.symbol
        if (!symbol.isLemma(context.session)) return
        val broken = buildList {
            if (!declaration.returnTypeRef.coneType.isUnit) add(LemmaRule.RESULT_TYPE)
            if (symbol.isPure(context.session)) add(LemmaRule.PURE)
            if (symbol.isOpenOrOverride) add(LemmaRule.OVERRIDABLE)
            if (declaration.isInline) add(LemmaRule.INLINE)
            if (declaration.isOperator) add(LemmaRule.OPERATOR)
            if (symbol.callableId?.isLocal != false) add(LemmaRule.LOCAL)
            if (declaration.body == null) add(LemmaRule.BODY)
        }
        for (rule in broken) reporter.reportFailure(Failure(FailureKind.INVALID_LEMMA, declaration.source, KotlinCondition.Lemma(rule)))
    }
}
