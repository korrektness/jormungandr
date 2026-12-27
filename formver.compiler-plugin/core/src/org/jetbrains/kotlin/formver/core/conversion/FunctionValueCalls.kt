/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.core.embeddings.callables.insertCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.locality.plugin.CallArgumentLocalitiesMapper
import org.jetbrains.kotlin.formver.locality.plugin.Locality

/** Both `f(args)` and `f.invoke(args)` pass every input positionally to the function type's `invoke`. */
internal fun StmtConversionContext.convertFunctionValueCall(call: FirFunctionCall, symbol: FirFunctionSymbol<*>): ExpEmbedding {
    val slots = call.callSlots(symbol)
    check(slots.isInFormalOrder(allowMissingTail = false)) { "Non-positional inputs to ${symbol.callableId}" }
    val receiver = checkNotNull(call.dispatchReceiver)
    val inputs = slots.parameters.map { it.second }
    val function = prepareInvocation(call, receiver, inputs, embedType(call), InvocationSite.Direct)
    val invocation = function.invoke(inputs.map { callOperand(call, it) })
    return function.declaration?.let { blockOf(it, invocation) } ?: invocation
}

/** A scope function supplies the inputs itself. Its callback may precede the scope receiver in the source. */
internal enum class InvocationSite { Direct, Scope, ScopeCallbackFirst }

/** [declaration] runs at the function operand's position. [invoke] takes the inputs in evaluation order. */
internal data class FunctionValueCall(val declaration: Declare?, val invoke: (List<CallOperand>) -> ExpEmbedding)

internal fun StmtConversionContext.prepareInvocation(
    call: FirFunctionCall, receiver: FirExpression, inputs: List<FirExpression>, result: TypeEmbedding, site: InvocationSite,
): FunctionValueCall {
    val direct = site == InvocationSite.Direct
    if (direct) pureCallbackInvocation(receiver, call.resolvedType)?.let { apply ->
        return FunctionValueCall(null) { operands -> evaluateOperands(operands).around { apply(it.single()) } }
    }
    val function = operandOf(call, receiver)
    val value = function.value.ignoringMetaNodes()
    if (value is CallableReferenceValue && (receiver is FirCallableReferenceAccess || receiver is FirPropertyAccessExpression)) {
        executionAudit.evaluate(receiver)
        return FunctionValueCall(value.capture) { operands ->
            evaluateAdapterInputs(operands).around { args -> invokeCallableReference(call, value, inputs, args, result) }
        }
    }
    if (value is LambdaExp && (!direct || receiver is FirPropertyAccessExpression)) {
        executionAudit.evaluate(receiver)
        return FunctionValueCall(null) { operands ->
            evaluateOperands(operands).around { args ->
                withCallSite(call, inputs.takeIf { direct }) {
                    if (direct) value.insertCall(args, this, result) else value.insertCall(args, this)
                }
            }
        }
    }
    val saved = if (site == InvocationSite.ScopeCallbackFirst) savedOperand(function) else null
    val target = saved?.let { CallOperand(null, it.variable) } ?: function
    val written = if (direct) listOf(receiver) + inputs else null
    val borrowed = written?.let { borrowedArguments(call, it) }.orEmpty()
    val escape = exceptionEscape.takeUnless { isInlinedParameterOfCheckedFunction(value) }
    return FunctionValueCall(saved) { operands ->
        evaluateOperands(listOf(target) + operands).around { args ->
            withCallSite(call, written) { withExceptionEscape(escape) { invokeFunctionValue(args, borrowed, result) } }
        }
    }
}

private fun StmtConversionContext.borrowedArguments(call: FirFunctionCall, inputs: List<FirExpression>): Set<Int> = context(checkerContext) {
    val localities = CallArgumentLocalitiesMapper.mapArgumentTypeFactsOf(call).toMap()
    inputs.indices.filterTo(mutableSetOf()) { localities[inputs[it]] == Locality.Local }
}
