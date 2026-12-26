/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperandUse
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType

/** A run of code of the program that it does not show, which may write what [InvocationTarget.Unmodelled] says. */
internal fun runUnmodelled(operands: List<InvocationOperand>): Invocation =
    invokeUnmodelled(InvocationTarget.Unmodelled(Effect.Unknown), operands, exit = null)

/**
 * An `equals` or `toString` of the program that no call in the source names. Its operands have been given up before, by
 * [passToGeneratedCode] or by an earlier call.
 */
internal fun StmtConversionContext.runImplicitCall(): Invocation =
    invokeUnmodelled(
        InvocationTarget.Unmodelled(Effect.Unknown), emptyList(),
        exceptionalExit(KotlinCondition.ExceptionSource.UNSPECIFIED_CALL, Effect.Unknown).takeIf { mayThrow() },
    )

/**
 * Evaluates [operands] in order, each into its variable, for the comparison after this node, which reads the variables as shared
 * objects. [uses] says by position whether the caller still owns an object afterwards.
 */
internal fun passToGeneratedCode(operands: List<Pair<VariableEmbedding, ExpEmbedding>>, uses: List<OperandUse>): Invocation = invokeUnmodelled(
    InvocationTarget.Unmodelled(generatedComparisonEffect),
    operands.zip(uses) { (variable, value), use -> InvocationOperand(blockOf(Declare(variable, value), variable), use) },
    exit = null,
)

/**
 * An unmodelled read evaluates [receiver], has [effect] and yields an arbitrary [type] value. [access] is the property access of
 * the program that reads through [receiver], which takes the mode of its dispatch receiver.
 */
internal fun StmtConversionContext.readUnmodelled(
    type: TypeEmbedding, receiver: ExpEmbedding?, effect: Effect, mayWrite: Boolean = false,
    access: FirQualifiedAccessExpression? = null,
): ExpEmbedding {
    val use = access?.takeIf { receiver != null }?.let { operandUses(it, listOf(it.dispatchReceiver), listOf(unreadReceiverMode)) }?.single()
    val read = invokeUnmodelled(
        InvocationTarget.Unmodelled(effect, mayWrite),
        listOfNotNull(receiver?.let { InvocationOperand(it, use ?: OperandUse(unreadReceiverMode, denotes = null)) }),
        exit = null,
    )
    return blockOf(read, unconstrainedValue(type))
}

/**
 * A call of the opaque function object [receiver] with [args], which is code that the program does not show. Its result is a
 * fresh value of [returnType]. The function may write to the arguments at the indices [borrowed] and may keep the others. A call that the program writes gives itself and its operands as [written].
 * [checkedInCaller] says that no condition of this function is checked where the call's exception leaves it.
 */
internal fun StmtConversionContext.invokeFunctionValue(
    receiver: ExpEmbedding, args: List<ExpEmbedding>, borrowed: Set<Int>, returnType: TypeEmbedding,
    written: Pair<FirElement, List<FirExpression>>? = null,
    checkedInCaller: Boolean = false,
): ExpEmbedding {
    if (checkedInCaller && exceptionEscape != null) return withExceptionEscape(null) {
        invokeFunctionValue(receiver, args, borrowed, returnType, written)
    }
    val rules = unshownCalleeModes(args.size + 1, borrowed.mapTo(mutableSetOf()) { it + 1 })
    val uses = written?.let { (call, operands) -> operandUses(call, operands, rules) } ?: rules.generated()
    val operands = (listOf(receiver) + args).mapIndexed { index, value -> InvocationOperand(value, uses[index]) }
    val call = invokeUnmodelled(
        InvocationTarget.Unmodelled(Effect.Unknown, mayWrite = true), operands,
        exceptionalExit(KotlinCondition.ExceptionSource.FUNCTION_OBJECT, Effect.Unknown).takeIf { mayThrow() },
    )
    return blockOf(call, unconstrainedValue(returnType))
}
