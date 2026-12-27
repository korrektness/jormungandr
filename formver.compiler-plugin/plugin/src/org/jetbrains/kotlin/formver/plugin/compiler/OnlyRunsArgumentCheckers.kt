/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirNamedFunctionChecker
import org.jetbrains.kotlin.fir.declarations.FirAnonymousFunction
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.getSingleMatchedExpectForActualOrNull
import org.jetbrains.kotlin.fir.declarations.impl.FirDefaultPropertyAccessor
import org.jetbrains.kotlin.fir.declarations.utils.isActual
import org.jetbrains.kotlin.fir.declarations.utils.isExpect
import org.jetbrains.kotlin.fir.declarations.utils.isSuspend
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.fir.expressions.impl.FirElseIfTrueCondition
import org.jetbrains.kotlin.fir.expressions.impl.FirUnitExpression
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.references.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.types.*
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.common.Failure
import org.jetbrains.kotlin.formver.common.FailureKind
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.OnlyRunsArgumentRule
import org.jetbrains.kotlin.formver.common.reportFailure
import org.jetbrains.kotlin.formver.core.conversion.isSynchronized
import org.jetbrains.kotlin.formver.core.conversion.onlyRunsArgument
import org.jetbrains.kotlin.formver.core.conversion.synchronizesThreads
import org.jetbrains.kotlin.formver.facts.isFunctionValueInvoke
import org.jetbrains.kotlin.name.StandardClassIds

/** Checks where `@OnlyRunsArgument` is written, and that the body of an `actual` function with it keeps its promise. */
internal object OnlyRunsArgumentChecker : FirNamedFunctionChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirNamedFunction) {
        if (!declaration.symbol.onlyRunsArgument(context.session)) return
        val rule = when {
            !declaration.isExpect && !declaration.isActual || declaration.symbol.getContainingClassSymbol() != null -> OnlyRunsArgumentRule.TARGET
            !declaration.takesOneCallback() -> OnlyRunsArgumentRule.SIGNATURE
            declaration.isActual && !OnlyRunsArgumentBody(declaration.valueParameters.single().symbol, context.session).accepts(declaration) -> OnlyRunsArgumentRule.BODY
            else -> return
        }
        reporter.report(declaration, rule)
    }

    context(context: CheckerContext)
    private fun FirNamedFunction.takesOneCallback(): Boolean {
        val callback = valueParameters.singleOrNull()?.returnTypeRef?.coneType ?: return false
        return receiverParameter == null && contextParameters.isEmpty() && typeParameters.isEmpty() && !symbol.isSuspend &&
                returnTypeRef.coneType.isUnit && callback.isBasicFunctionType(context.session) && callback.typeArguments.size == 1 &&
                !callback.isMarkedNullable
    }
}

/** Checks that an `actual` function repeats the `@OnlyRunsArgument` of its `expect` function, which callers in common code see. */
internal object OnlyRunsArgumentActualChecker : FirNamedFunctionChecker(MppCheckerKind.Platform) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirNamedFunction) {
        if (!declaration.isActual || declaration.symbol.onlyRunsArgument(context.session)) return
        val expect = declaration.symbol.getSingleMatchedExpectForActualOrNull() as? FirFunctionSymbol<*> ?: return
        if (expect.onlyRunsArgument(context.session)) reporter.report(declaration, OnlyRunsArgumentRule.ACTUAL)
    }
}

context(context: CheckerContext)
private fun DiagnosticReporter.report(declaration: FirNamedFunction, rule: OnlyRunsArgumentRule) {
    reportFailure(Failure(FailureKind.INVALID_ONLY_RUNS_ARGUMENT, declaration.source, KotlinCondition.OnlyRunsArgument(rule)))
}

/**
 * Decides whether a body, whenever it returns normally, has run [callback] at most once and otherwise changed nothing.
 * It accepts only the forms listed in SPECIFICATIONS.md, "Functions that only run their argument".
 */
private class OnlyRunsArgumentBody(private val callback: FirValueParameterSymbol, private val session: FirSession) {
    private var runs = 0
    private val entered = mutableSetOf<FirNamedFunctionSymbol>()

    fun accepts(function: FirNamedFunction): Boolean = allowsBodyOf(function.symbol) && runs <= 1

    private fun allows(element: FirElement): Boolean = when (element) {
        is FirLiteralExpression, is FirElseIfTrueCondition, is FirUnitExpression -> true
        is FirBlock -> element.statements.all(::allows)
        is FirReturnExpression -> allows(element.result)
        is FirProperty -> element.delegate == null && element.initializer?.let(::allows) != false
        is FirBooleanOperatorExpression -> allows(element.leftOperand) && allows(element.rightOperand)
        is FirWhenExpression -> element.subjectVariable == null && element.branches.all { allows(it.condition) && allows(it.result) }
        is FirThrowExpression -> element.neverReturnsNormally()
        is FirFunctionCall -> allowsCall(element)
        is FirPropertyAccessExpression -> allowsRead(element)
        else -> false
    }

    private fun allowsRead(read: FirPropertyAccessExpression): Boolean {
        val symbol = read.calleeReference.symbol as? FirPropertySymbol ?: return false
        return symbol.isVal && !symbol.isExpect && !symbol.hasDelegate && !symbol.synchronizesThreads(session) && symbol.origin == FirDeclarationOrigin.Source &&
                (symbol.isLocal || symbol.callableId?.classId == null && symbol.receiverParameterSymbol == null && symbol.hasDefaultGetter())
    }

    private fun allowsCall(call: FirFunctionCall): Boolean {
        val callee = call.calleeReference.toResolvedCallableSymbol() as? FirNamedFunctionSymbol
        if (callee?.isFunctionValueInvoke(session) == true && call.arguments.isEmpty() &&
            (call.dispatchReceiver as? FirPropertyAccessExpression)?.calleeReference?.symbol == callback
        ) {
            runs++
            return true
        }
        if (call.resolvedType.isNothing) return call.neverReturnsNormally()
        if (callee == null) return false
        if (callee.callableId?.classId == StandardClassIds.Boolean && callee.name.asString() == "not") {
            return call.dispatchReceiver?.let(::allows) == true
        }
        if (!callee.takesOnlyValueArguments() || !call.arguments.all(::allows)) return false
        if (callee.origin != FirDeclarationOrigin.Source && callee.callableId?.packageName == StandardClassIds.BASE_KOTLIN_PACKAGE) {
            return callee.name.asString() in setOf("assert", "check", "require") && call.arguments.size == 1
        }
        return call.arguments.size == callee.valueParameterSymbols.size && allowsBodyOf(callee)
    }

    @OptIn(SymbolInternals::class)
    private fun allowsBodyOf(callee: FirNamedFunctionSymbol): Boolean {
        if (callee.origin != FirDeclarationOrigin.Source || callee.isSynchronized(session) || !entered.add(callee)) return false
        return (callee.fir.body?.let(::allows) == true).also { entered.remove(callee) }
    }

    private fun FirNamedFunctionSymbol.takesOnlyValueArguments(): Boolean =
        callableId?.classId == null && receiverParameterSymbol == null && contextParameterSymbols.isEmpty()

    /** Whether [this], a `throw` or a call of type `Nothing`, neither uses [callback] nor returns from the function it is in. */
    private fun FirElement.neverReturnsNormally(): Boolean {
        var escapes = false
        accept(object : FirVisitorVoid() {
            override fun visitElement(element: FirElement) {
                if ((element as? FirQualifiedAccessExpression)?.calleeReference?.symbol == callback) escapes = true
                if (element is FirReturnExpression && element.target.labeledElement !is FirAnonymousFunction) escapes = true
                element.acceptChildren(this)
            }
        })
        return !escapes
    }
}

@OptIn(SymbolInternals::class)
private fun FirPropertySymbol.hasDefaultGetter(): Boolean = fir.getter.let { it == null || it is FirDefaultPropertyAccessor }
