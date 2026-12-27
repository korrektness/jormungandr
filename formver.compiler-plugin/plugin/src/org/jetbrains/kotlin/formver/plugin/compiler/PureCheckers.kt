/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirCallableDeclarationChecker
import org.jetbrains.kotlin.fir.declarations.FirCallableDeclaration
import org.jetbrains.kotlin.fir.declarations.FirPropertyAccessor
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.formver.common.PurityCondition
import org.jetbrains.kotlin.formver.common.PurityRule
import org.jetbrains.kotlin.formver.common.purityFailure
import org.jetbrains.kotlin.formver.common.reportFailure
import org.jetbrains.kotlin.formver.core.conversion.isSynchronized
import org.jetbrains.kotlin.formver.core.isPure

/**
 * Rejects a `@Pure` function that is `@Synchronized`, and a `@Pure` property with a `@Synchronized` getter: a call takes
 * a monitor, which makes writes of other threads visible.
 */
internal object PureDeclarationChecker : FirCallableDeclarationChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirCallableDeclaration) {
        if (declaration is FirPropertyAccessor) return
        val symbol = declaration.symbol
        val function = if (symbol is FirPropertySymbol) symbol.getterSymbol else symbol as? FirFunctionSymbol<*>
        if (!symbol.isPure(context.session) || function?.isSynchronized(context.session) != true) return
        reporter.reportFailure(purityFailure(declaration.source, PurityCondition(PurityRule.SYNCHRONIZED, symbol)))
    }
}
