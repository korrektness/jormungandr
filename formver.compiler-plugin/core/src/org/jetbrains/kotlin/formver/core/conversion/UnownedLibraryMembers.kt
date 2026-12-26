/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.core.boundDispatchReceiver
import org.jetbrains.kotlin.formver.core.contextAndExplicitArguments
import org.jetbrains.kotlin.formver.common.Failure
import org.jetbrains.kotlin.formver.common.FailureKind
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.externalSpecificationSymbol
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.fir.symbols.impl.*
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.uniqueness.plugin.Uniqueness
import org.jetbrains.kotlin.formver.uniqueness.plugin.receiverRequiringModelOwnership
import org.jetbrains.kotlin.formver.uniqueness.plugin.resolveTerminalUniqueness
import org.jetbrains.kotlin.formver.readonly.plugin.isPure
import org.jetbrains.kotlin.formver.uniqueness.plugin.uncheckedModelResultUniqueness
import org.jetbrains.kotlin.formver.core.linearization.*

/**
 * Converts [access] on the unchecked path if its external model requires a receiver that [ownsReceiverBefore] does not
 * find owned at [element]; returns `null` for any other access. The result has the ownership given by [uncheckedModelResultUniqueness], and
 * the `size` of a Collection or a Map is at least 0. An immutable receiver counts as owned. The operands
 * are used as [operandUses] says, with the modes of [unshownCalleeModes] where the checker gives none.
 */
fun StmtConversionContext.convertUnownedSpecifiedMember(
    access: FirQualifiedAccessExpression,
    element: FirElement = access,
): ExpEmbedding? {
    val callee = access.toResolvedCallableSymbol() ?: return null
    val receiver = context(checkerContext) { access.receiverRequiringModelOwnership(callee) } ?: return null
    convertImmutableMember(access, callee, receiver)?.let { return it }
    val checked = ownershipFrame.analysis?.takeIf { it.accessInput(access) != null }?.declaresOwnedReceiverAt(access, receiver)
    val uncheckedResult = context(checkerContext) { access.uncheckedModelResultUniqueness(callee) }
    val readWithoutAccessNode = checked == null && (callee.isPure(session) || element !== access) &&
            context(checkerContext) { access.resolveTerminalUniqueness() == uncheckedResult }
    if (checked == true || (readWithoutAccessNode && ownsReceiverBefore(element, receiver))) {
        if (!ownsReceiverBefore(element, receiver)) {
            throw UnsupportedFeatureException(access.source, "external model receiver ownership in this body")
        }
        return null
    }
    val member = callee.callableId?.asSingleFqName()?.asString() ?: callee.name.asString()
    reportWarning(Failure(FailureKind.UNCHECKED_LIBRARY_CALL, access.source, KotlinCondition.UncheckedLibraryCall(member)))
    val arguments = (access as? FirFunctionCall)?.contextAndExplicitArguments ?: access.contextArguments
    val expected = access.declaredArgumentTypes(callee, session)
    val operands = listOf(receiver) + arguments
    val evaluated = evaluateOperands(operands.map { operand(it, expected[it], it === access.boundDispatchReceiver) })
    val effect = access.callEffect(session)
    val isPure = callee.externalSpecificationSymbol(session).isPure(session)
    val uses = operandUses(access, operands, unshownCalleeModes(operands.size))
    val mayThrowHere = mayThrow() && (access as? FirFunctionCall)?.isExceptionFreeLibraryCall(session) != true
    return evaluated.around { values ->
        val passed = values.zip(uses, ::InvocationOperand)
        val invocation = invokeUnmodelled(
            InvocationTarget.Unmodelled(
                effect,
                mayWrite = access is FirFunctionCall && !isPure,
            ),
            passed,
            exceptionalExit(KotlinCondition.ExceptionSource.UNSPECIFIED_CALL, effect, callee)
                .takeIf { mayThrowHere },
        )
        val type = embedType(access.resolvedType)
        blockOf(
            invocation,
            when {
                uncheckedResult == Uniqueness.Unique -> unconstrainedOwnedValue(type)
                callee.name == SIZE && callee is FirPropertySymbol && isIntSized(receiver) -> nonNegativeValue(type)
                else -> unconstrainedValue(type)
            },
        )
    }
}

private val SIZE = Name.identifier("size")

/**
 * An `Int` value known only to be at least 0: the `size` of a Collection or a Map. It is a pure expression, so a
 * specification may read it.
 */
private fun StmtConversionContext.nonNegativeValue(type: TypeEmbedding): ExpEmbedding {
    val declaration = declareAnonVar(type, null)
    val value = declaration.variable
    val facts = value.withInvariants { proven = true }
    return blockOf(declaration, facts, If(OperatorExpEmbeddings.GeIntInt(value, IntLit(0)), value, IntLit(0), type))
}
