/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.fir.symbols.impl.*
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.formver.common.CalleeModel
import org.jetbrains.kotlin.formver.common.Failure
import org.jetbrains.kotlin.formver.common.FailureKind
import org.jetbrains.kotlin.formver.common.FunctionBinding
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.boundDispatchReceiver
import org.jetbrains.kotlin.formver.core.contextAndExplicitArguments
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.linearization.*
import org.jetbrains.kotlin.formver.readonly.plugin.isPure
import org.jetbrains.kotlin.formver.uniqueness.plugin.Uniqueness
import org.jetbrains.kotlin.formver.uniqueness.plugin.receiverRequiringModelOwnership
import org.jetbrains.kotlin.formver.uniqueness.plugin.resolveTerminalUniqueness
import org.jetbrains.kotlin.formver.uniqueness.plugin.uncheckedModelResultUniqueness
import org.jetbrains.kotlin.name.Name

/** A read outside the analysed graph can use the model only if its result ownership agrees with the checker's. */
internal fun StmtConversionContext.canUseOwnedModel(
    access: FirQualifiedAccessExpression, callee: FirCallableSymbol<*>, receiver: FirExpression, element: FirElement = access,
): Boolean {
    val analysis = ownershipFrame.analysis
    if (analysis?.accessInput(access) != null) {
        if (!analysis.declaresOwnedReceiverAt(access, receiver)) return false
        if (!context(checkerContext) { ownershipFrame.canUseReceiverFacts(receiver) }) {
            throw UnsupportedFeatureException(access.source, "external model receiver ownership in this body")
        }
        return true
    }
    return (callee.isPure(session) || element !== access) && ownsReceiverBefore(element, receiver) &&
            context(checkerContext) { access.resolveTerminalUniqueness() == access.uncheckedModelResultUniqueness(callee) }
}

/** Converts a property on an immutable or unchecked receiver, or returns null for an ordinary read. */
internal fun StmtConversionContext.convertUnownedSpecifiedMember(
    access: FirPropertyAccessExpression, element: FirElement = access,
): ExpEmbedding? {
    val callee = access.toResolvedCallableSymbol() ?: return null
    val receiver = context(checkerContext) { access.receiverRequiringModelOwnership(callee) } ?: return null
    return withModelReceiver(access, callee, receiver, element, unknownEquality = false) { null }
}

/** Selects the unchecked, equality-search, loop or immutable path. Other calls continue with the selected model. */
internal fun StmtConversionContext.convertModelCall(
    call: FirFunctionCall, callee: FirFunctionSymbol<*>, binding: FunctionBinding?,
): ExpEmbedding? {
    val receiver = context(checkerContext) { call.receiverRequiringModelOwnership(callee) }
    val query = if (binding?.kind == CalleeModel.BUNDLED && callee.unwrapFakeOverrides().callableId in equalityQueries)
        call.arguments.single() else null
    val unknown = query != null && !hasKnownEquality(query.resolvedType)
    return withModelReceiver(call, callee, receiver, call, unknown) {
        if (query != null) {
            if (unknown) return convertUnknownEqualityQuery(call, callee, query)
            registerFixedEquality(query.resolvedType)
        }
        registerKeyEquality(call)
        if (binding?.userModel != null) null else convertStdlibHof(call, callee)
    }
}

private inline fun StmtConversionContext.withModelReceiver(
    access: FirQualifiedAccessExpression, callee: FirCallableSymbol<*>, receiver: FirExpression?, element: FirElement,
    unknownEquality: Boolean, special: () -> ExpEmbedding?,
): ExpEmbedding? {
    if (receiver == null) return special()
    val immutable = isImmutableView(receiver)
    if (immutable) {
        special()?.let { return it }
        convertImmutableMember(access, callee, receiver)?.let { return it }
    }
    if (canUseOwnedModel(access, callee, receiver, element)) return if (immutable) null else special()
    val mayWrite = access is FirFunctionCall && (unknownEquality || !callee.isPure(session))
    return uncheckedMember(access, callee, receiver, mayWrite, element)
}

private fun StmtConversionContext.uncheckedMember(
    access: FirQualifiedAccessExpression, callee: FirCallableSymbol<*>, receiver: FirExpression, mayWrite: Boolean, site: FirElement,
): ExpEmbedding {
    val uncheckedResult = context(checkerContext) { access.uncheckedModelResultUniqueness(callee) }
    val member = callee.callableId?.asSingleFqName()?.asString() ?: callee.name.asString()
    reportWarning(Failure(FailureKind.UNCHECKED_LIBRARY_CALL, access.source, KotlinCondition.UncheckedLibraryCall(member)))
    val arguments = (access as? FirFunctionCall)?.contextAndExplicitArguments ?: access.contextArguments
    val expected = access.declaredArgumentTypes(callee, session)
    val operands = listOf(receiver) + arguments
    val evaluated = evaluateOperands(operands.map { operand(it, expected[it], it === access.boundDispatchReceiver) })
    val effect = access.callEffect(session)
    val uses = operandUses(site, operands, unshownCalleeModes(operands.size))
    val mayThrowHere = mayThrow() && (access as? FirFunctionCall)?.isExceptionFreeLibraryCall(session) != true
    return evaluated.around { values ->
        val invocation = invokeUnmodelled(
            InvocationTarget.Unmodelled(effect, mayWrite),
            values.zip(uses, ::InvocationOperand),
            if (mayThrowHere) exceptionalExit(KotlinCondition.ExceptionSource.UNSPECIFIED_CALL, effect, callee) else null,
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
