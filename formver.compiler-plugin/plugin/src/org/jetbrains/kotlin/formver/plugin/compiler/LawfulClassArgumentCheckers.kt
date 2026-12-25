/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.KtRealSourceElementKind
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.expression.FirQualifiedAccessExpressionChecker
import org.jetbrains.kotlin.fir.analysis.checkers.expression.FirTypeOperatorCallChecker
import org.jetbrains.kotlin.fir.analysis.checkers.type.FirResolvedTypeRefChecker
import org.jetbrains.kotlin.fir.expressions.FirOperation
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirTypeOperatorCall
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.resolve.symbol
import org.jetbrains.kotlin.fir.types.*
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.LawRule
import org.jetbrains.kotlin.formver.common.PluginConfiguration
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.common.reportLaw
import org.jetbrains.kotlin.formver.core.conversion.ProgramConverter
import org.jetbrains.kotlin.formver.core.conversion.hasKnownEquality
import org.jetbrains.kotlin.formver.core.conversion.isTrustedLawfulCast
import org.jetbrains.kotlin.formver.core.conversion.lawfulClassArguments
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.StandardClassIds
import org.jetbrains.kotlin.types.AbstractTypeChecker

class LawfulClassTypeRefChecker(private val config: PluginConfiguration) : FirResolvedTypeRefChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(typeRef: FirResolvedTypeRef) {
        val source = typeRef.source?.takeIf { it.kind == KtRealSourceElementKind } ?: return
        checkClassArguments(source, listOf(typeRef.coneType), config)
    }
}

class LawfulClassAccessChecker(private val config: PluginConfiguration) : FirQualifiedAccessExpressionChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(expression: FirQualifiedAccessExpression) {
        val source = expression.source?.takeIf { it.kind == KtRealSourceElementKind } ?: return
        val types = listOfNotNull(expression.resolvedType, expression.dispatchReceiver?.resolvedType) +
                expression.typeArguments.mapNotNull { it.toConeTypeProjection().type }
        checkClassArguments(source, types, config)
    }
}

/**
 * Rejects a reified type argument that names an argument of a class type parameter with `@LawfulEquality`. A runtime check
 * against the reified parameter compares only classes, so it accepts an object with any other argument. The check covers
 * calls that the compiler generates, such as those of a delegate.
 */
object LawfulReifiedArgumentChecker : FirQualifiedAccessExpressionChecker(MppCheckerKind.Common) {
    private val arrayFactories = setOf(
        CallableId(StandardClassIds.BASE_KOTLIN_PACKAGE, Name.identifier("arrayOf")),
        CallableId(StandardClassIds.BASE_KOTLIN_PACKAGE, Name.identifier("arrayOfNulls")),
        CallableId(StandardClassIds.BASE_KOTLIN_PACKAGE, Name.identifier("emptyArray")),
        CallableId(StandardClassIds.BASE_COLLECTIONS_PACKAGE, Name.identifier("toTypedArray")),
    )

    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(expression: FirQualifiedAccessExpression) {
        val callee = expression.toResolvedCallableSymbol() ?: return
        if (callee.callableId in arrayFactories) return
        callee.typeParameterSymbols.zip(expression.typeArguments).forEach { (parameter, projection) ->
            val argument = projection.toConeTypeProjection().type ?: return@forEach
            if (!parameter.isReified || !argument.namesLawfulClassArguments(mutableSetOf())) return@forEach
            val detail = "${argument.renderReadable()} for ${parameter.name} of ${callee.callableId}"
            reporter.reportLaw(expression.source, KotlinCondition.Law(LawRule.EQUALITY_CLASS_REIFIED, detail = detail))
        }
    }
}

object LawfulClassCastChecker : FirTypeOperatorCallChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(expression: FirTypeOperatorCall) {
        if (expression.operation !in setOf(FirOperation.AS, FirOperation.SAFE_AS)) return
        val target = expression.conversionTypeRef.coneType
        if (!target.namesLawfulClassArguments(mutableSetOf())) return
        val operand = expression.arguments.single().resolvedType
        val typeContext = context.session.typeContext
        if (AbstractTypeChecker.isSubtypeOf(typeContext, operand, target.withNullability(true, typeContext))) return
        if (isTrustedLawfulCast(expression)) return
        reporter.reportLaw(expression.source, KotlinCondition.Law(LawRule.EQUALITY_CLASS_CAST, detail = target.renderReadable()))
    }
}

context(context: CheckerContext)
private fun ConeKotlinType.namesLawfulClassArguments(visited: MutableSet<ConeKotlinType>): Boolean = visited.add(this) &&
        (lawfulClassArguments(this, context.session).isNotEmpty() || contains { type ->
            type is ConeTypeParameterType && type.lookupTag.symbol.resolvedBounds.any { it.coneType.namesLawfulClassArguments(visited) }
        })

context(context: CheckerContext, reporter: DiagnosticReporter)
private fun checkClassArguments(source: KtSourceElement, types: List<ConeKotlinType>, config: PluginConfiguration) {
    val arguments = types.flatMap { lawfulClassArguments(it, context.session) }.distinct()
    if (arguments.isEmpty()) return
    val converter = ProgramConverter(context.session, config, context, reporter)
    for ((owner, type) in arguments) {
        val known = try {
            converter.hasKnownEquality(type)
        } catch (e: UnsupportedFeatureException) {
            reporter.reportLaw(source, KotlinCondition.Law(LawRule.EQUALITY_CLASS_ARGUMENT, detail = "${type.renderReadable()} on $owner (${e.message})"))
            continue
        }
        if (!known) {
            reporter.reportLaw(source, KotlinCondition.Law(LawRule.EQUALITY_CLASS_ARGUMENT, detail = "${type.renderReadable()} on $owner"))
        }
    }
}
