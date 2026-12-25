/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.builtins.StandardNames
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.utils.isLateInit
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirLiteralExpression
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirSmartCastExpression
import org.jetbrains.kotlin.fir.expressions.FirStringConcatenationCall
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.expressions.FirWhenSubjectExpression
import org.jetbrains.kotlin.fir.expressions.argument
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.If
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.StandardClassIds

/**
 * The operands of a membership test in a range written at the test: [element], and the ends [low], or `null` for zero, and
 * [high]. The backend turns such a test into `low <= element && element <= high`. It evaluates the operands with effects in the
 * order low, high, element, and the others where it compares them. When only [high] has effects, it is evaluated only if
 * `low <= element` holds.
 */
internal class RangeTest(val low: FirExpression?, val high: FirExpression, val element: FirExpression) {
    private val operands = listOfNotNull(low, high, element)

    /** Whether the backend evaluates [high] only when `low <= element` holds. */
    val mayLeaveOutHigh: Boolean
        get() = low?.isReadWhereCompared() != false && element.isReadWhereCompared() && !high.isReadWhereCompared()

    /** Rejects a local that another operand may assign, since whether the test sees the assigned value depends on the operands' forms. */
    fun rejectReassignedOperands() {
        for (operand in operands) {
            val local = operand.readLocal() ?: continue
            if (operands.any { it !== operand && local in it.assignedLocals() }) throw UnsupportedFeatureException(
                operand.source, "a range test that reads '${local.name}' while another of its operands may assign it",
            )
        }
    }
}

private val rangesPackage = FqName("kotlin.ranges")
private val rangeFactories = setOf("rangeTo", "rangeUntil", "until")
private val indicesPackages = setOf(FqName("kotlin.collections"), FqName("kotlin.text"))

/** The operands of this call when it is a membership test in a range written at the test. */
internal fun FirFunctionCall.rangeTest(session: FirSession): RangeTest? {
    val id = toResolvedCallableSymbol()?.callableId ?: return null
    if (id.callableName.asString() != "contains" || id.packageName != rangesPackage || arguments.size != 1) return null
    val range = explicitReceiver ?: return null
    val source = range.toResolvedCallableSymbol(session)?.callableId ?: return null
    val receiver = (range as? FirFunctionCall)?.explicitReceiver ?: (range as? FirPropertyAccessExpression)?.explicitReceiver ?: return null
    val name = source.callableName.asString()
    return when {
        range is FirPropertyAccessExpression -> RangeTest(null, receiver, argument).takeIf { name == "indices" && source.packageName in indicesPackages }
        range !is FirFunctionCall || range.arguments.size != 1 || name !in rangeFactories -> null
        source.packageName != rangesPackage && source.packageName != StandardNames.BUILT_INS_PACKAGE_FQ_NAME -> null
        else -> RangeTest(receiver, range.argument, argument)
    }
}

private fun FirExpression.readLocal(): FirPropertySymbol? = when (this) {
    is FirSmartCastExpression -> originalExpression.readLocal()
    is FirPropertyAccessExpression -> (calleeReference.symbol as? FirPropertySymbol)?.takeIf { it.isLocal && !it.hasDelegate }
    else -> null
}

private fun FirExpression.isConstant(): Boolean = when (this) {
    is FirLiteralExpression -> true
    is FirPropertyAccessExpression -> (calleeReference.symbol as? FirPropertySymbol)?.resolvedStatus?.isConst == true
    is FirStringConcatenationCall -> arguments.all { it.isConstant() }
    is FirFunctionCall -> toResolvedCallableSymbol()?.callableId?.packageName == StandardNames.BUILT_INS_PACKAGE_FQ_NAME &&
            explicitReceiver?.isConstant() == true && arguments.all { it.isConstant() }
    else -> false
}

private fun FirExpression.isReadWhereCompared(): Boolean = when (this) {
    is FirSmartCastExpression -> originalExpression.isReadWhereCompared()
    is FirThisReceiverExpression, is FirWhenSubjectExpression -> true
    is FirPropertyAccessExpression -> calleeReference.symbol is FirValueParameterSymbol || readLocal() != null || isConstant()
    else -> isConstant()
}

private fun ProgramConversionContext.runsNoCode(expression: FirExpression): Boolean = when (expression) {
    is FirSmartCastExpression -> runsNoCode(expression.originalExpression)
    is FirPropertyAccessExpression -> expression.isReadWhereCompared() ||
            (expression.calleeReference.symbol as? FirPropertySymbol)?.let {
                !it.hasDelegate && !it.isLateInit && isGuaranteedDefaultProperty(it)
            } == true && expression.dispatchReceiver?.let { runsNoCode(it) } != false
    else -> expression.isReadWhereCompared()
}

private val ConeKotlinType.comparesWithoutProgramCode: Boolean
    get() = classId in StandardClassIds.primitiveTypes || classId in StandardClassIds.unsignedTypes || classId == StandardClassIds.String

/**
 * [result], the value of [call], where the backend may leave out the evaluation of the upper end of a range written there.
 * [convertRangeMembership] accounts for that itself, so [result] stays as it is when [isConverted] holds.
 */
internal fun StmtConversionContext.withOptionalUpperEnd(call: FirFunctionCall, isConverted: Boolean, result: ExpEmbedding): ExpEmbedding {
    val test = call.rangeTest(session) ?: return result
    test.rejectReassignedOperands()
    if (!allowsOpaqueExpression || isConverted) return result
    if (!test.mayLeaveOutHigh || runsNoCode(test.high)) return result
    if (test.low != null && !test.element.resolvedType.comparesWithoutProgramCode) throw UnsupportedFeatureException(
        test.high.source, "an upper range end with effects in a range of ${test.element.resolvedType}, which Kotlin may leave out",
    )
    val boolean = buildType { boolean() }
    return If(unconstrainedValue(boolean), result, unconstrainedValue(boolean), boolean)
}
