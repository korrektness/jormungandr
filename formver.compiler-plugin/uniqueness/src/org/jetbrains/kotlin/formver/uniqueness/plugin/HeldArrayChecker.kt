/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.fir.declarations.FirField
import org.jetbrains.kotlin.formver.common.FailureKind
import org.jetbrains.kotlin.formver.common.reportAttributeFailure
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirBasicDeclarationChecker
import org.jetbrains.kotlin.fir.declarations.FirAnonymousFunction
import org.jetbrains.kotlin.fir.declarations.FirAnonymousInitializer
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.FirValueParameter
import org.jetbrains.kotlin.fir.declarations.hasAnnotation
import org.jetbrains.kotlin.fir.declarations.toAnnotationClassId
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.declarations.utils.isInline
import org.jetbrains.kotlin.fir.declarations.utils.isOverride
import org.jetbrains.kotlin.fir.expressions.FirCallableReferenceAccess
import org.jetbrains.kotlin.fir.expressions.FirCheckNotNullCall
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirSafeCallExpression
import org.jetbrains.kotlin.fir.expressions.FirSmartCastExpression
import org.jetbrains.kotlin.fir.expressions.FirVariableAssignment
import org.jetbrains.kotlin.fir.expressions.FirWrappedArgumentExpression
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.expressions.unwrapArgument
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.types.FirTypeRef
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.locality.plugin.defaultHeldAnnotationId
import org.jetbrains.kotlin.formver.locality.plugin.receiverTemporaryInitializer
import org.jetbrains.kotlin.formver.uniqueness.plugin.UniquenessErrors.INVALID_HELD_ANNOTATION
import org.jetbrains.kotlin.formver.uniqueness.plugin.UniquenessErrors.INVALID_HELD_ARGUMENT
import org.jetbrains.kotlin.formver.uniqueness.plugin.UniquenessErrors.INVALID_HELD_ARRAY_USE
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name

private val pureAnnotationId = ClassId(FqName("org.jetbrains.kotlin.formver.plugin"), Name.identifier("Pure"))

/** Rejects each use of a held array that is not a read, and each misplaced `@Held`. */
object HeldArrayChecker : FirBasicDeclarationChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirDeclaration) {
        if (!declaration.hasBodyOfItsOwn() || declaration is FirAnonymousFunction) return
        // The walk of an enclosing body covers the declarations inside it.
        if (context.containingElements.any { it !== declaration && it is FirDeclaration && it.hasBodyOfItsOwn() }) return
        HeldArrayUses(context, reporter).walk(declaration)
    }

    private fun FirDeclaration.hasBodyOfItsOwn(): Boolean =
        this is FirFunction || this is FirProperty || this is FirField || this is FirAnonymousInitializer
}

private class HeldArrayUses(private val context: CheckerContext, private val reporter: DiagnosticReporter) : FirVisitorVoid() {
    private val session = context.session

    private fun report(element: FirElement, kind: FailureKind) {
        context(context, reporter) { reporter.reportAttributeFailure(element.source, kind) }
    }

    private fun FirExpression.isHeld(): Boolean = heldArraySymbol(session) != null

    override fun visitElement(element: FirElement) = walk(element)

    fun walk(element: FirElement) {
        if (element is FirDeclaration) checkAnnotations(element)
        if (element is FirExpression && element !is FirWrappedArgumentExpression && element.isHeld()) {
            report(element, INVALID_HELD_ARRAY_USE)
            evaluate(element)
            return
        }
        when (element) {
            is FirValueParameter ->
                if (element.symbol.isHeldParameter(session)) element.defaultValue?.let(::passHeld)
                else element.acceptChildren(this)
            is FirSafeCallExpression -> {
                consume(element.receiver)
                walk(element.selector)
            }
            is FirFunctionCall -> walkCall(element)
            is FirCallableReferenceAccess -> {
                val symbol = element.toResolvedCallableSymbol()
                if ((symbol as? FirPropertySymbol)?.isHeldArray(session) == true ||
                    (symbol as? FirFunctionSymbol<*>)?.valueParameterSymbols?.any { it.isHeldParameter(session) } == true
                ) report(element, INVALID_HELD_ARRAY_USE)
                element.acceptChildren(this)
            }
            is FirQualifiedAccessExpression ->
                if (element.isArrayLengthAccess()) consume((element.dispatchReceiver ?: element.extensionReceiver)!!)
                else element.acceptChildren(this)
            is FirProperty -> {
                val initializer = element.initializer
                if (element.symbol.receiverTemporaryInitializer != null && initializer != null) consume(initializer)
                else element.acceptChildren(this)
            }
            is FirVariableAssignment -> {
                val target = element.lValue
                if ((target as? FirPropertyAccessExpression)?.calleeReference?.symbol is FirPropertySymbol && target.isHeld()) consume(target)
                else walk(target)
                walk(element.rValue)
            }
            else -> element.acceptChildren(this)
        }
    }

    /** Walks [expression] where an allowed use takes it. */
    private fun consume(expression: FirExpression) {
        if (expression.isHeld()) evaluate(expression) else walk(expression)
    }

    /** Walks what evaluating the held array [expression] runs. */
    private fun evaluate(expression: FirExpression) {
        when (expression) {
            is FirSmartCastExpression -> evaluate(expression.originalExpression)
            is FirCheckNotNullCall -> evaluate(expression.arguments.single())
            is FirSafeCallExpression -> {
                consume(expression.receiver)
                (expression.selector as? FirExpression)?.let(::evaluate)
            }
            is FirPropertyAccessExpression -> expression.dispatchReceiver?.let(::walk)
            else -> {}
        }
    }

    private fun walkCall(call: FirFunctionCall) {
        val id = call.toResolvedCallableSymbol()?.callableId
        val copies = id?.classId == null && id?.packageName == FqName("kotlin.collections") &&
            id.callableName.asString() in setOf("copyOf", "copyOfRange", "copyInto")
        val dispatch = call.dispatchReceiver
        val extension = call.extensionReceiver
        if (dispatch != null) if (call.isArrayElementAccess() && !call.writesParameter()) consume(dispatch) else walk(dispatch)
        if (extension != null && extension !== dispatch) if (copies) consume(extension) else walk(extension)
        call.contextArguments.forEach(::walk)
        val mapping = call.resolvedArgumentMapping ?: return call.arguments.forEach(::walk)
        for ((argument, parameter) in mapping) {
            if (parameter.symbol.isHeldParameter(session)) passHeld(argument.unwrapArgument()) else walk(argument)
        }
    }

    private fun passHeld(value: FirExpression) {
        if (value.isHeld()) evaluate(value)
        else {
            report(value, INVALID_HELD_ARGUMENT)
            walk(value)
        }
    }

    private fun FirFunctionCall.writesParameter(): Boolean =
        id() == "set" && dispatchReceiver?.heldArraySymbol(session) is FirValueParameterSymbol

    private fun FirFunctionCall.id(): String? = toResolvedCallableSymbol()?.callableId?.callableName?.asString()

    private fun checkAnnotations(declaration: FirDeclaration) {
        if (declaration is FirFunction) {
            val allowed = declaration is FirNamedFunction && declaration.isFinal && !declaration.isOverride &&
                !declaration.isInline && !declaration.hasAnnotation(pureAnnotationId, session)
            for (parameter in declaration.valueParameters) {
                if (!parameter.returnTypeRef.isMarkedHeld()) continue
                val type = parameter.returnTypeRef.coneType
                if (!allowed || !type.isArrayType || type.scopeUniqueness == Uniqueness.Unique)
                    report(parameter, INVALID_HELD_ANNOTATION)
            }
            if (declaration.returnTypeRef.isMarkedHeld() || declaration.receiverParameter?.typeRef?.isMarkedHeld() == true)
                report(declaration, INVALID_HELD_ANNOTATION)
        }
        if (declaration is FirProperty && declaration.returnTypeRef.isMarkedHeld()) report(declaration, INVALID_HELD_ANNOTATION)
    }

    private fun FirTypeRef.isMarkedHeld(): Boolean = annotations.any { it.toAnnotationClassId(session) == defaultHeldAnnotationId }
}
