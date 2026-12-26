/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.uniqueness.plugin.OperandMode

/** A run of code of the program that it does not show, which may write what [InvocationTarget.Unmodelled] says. */
internal fun runUnmodelled(operands: List<InvocationOperand>): Invocation =
    Invocation(InvocationTarget.Unmodelled(Effect.Unknown), operands, buildType { unit() })

/**
 * An `equals` or `toString` of the program that no call in the source names. Its operands have been given up before, by
 * [passToGeneratedCode] or by an earlier call.
 */
internal fun StmtConversionContext.runImplicitCall(): Invocation =
    runUnmodelled(emptyList()).copy(exit = exceptionalExit(KotlinCondition.ExceptionSource.UNSPECIFIED_CALL, Effect.Unknown).takeIf { mayThrow() })

/**
 * Evaluates [operands] in order, each into its variable, for the comparison after this node, which reads the variables as shared
 * objects. With [mayKeep] the caller owns none of the objects afterwards.
 */
internal fun passToGeneratedCode(operands: List<Pair<VariableEmbedding, ExpEmbedding>>, mayKeep: Boolean): Invocation = Invocation(
    InvocationTarget.Unmodelled(generatedComparisonEffect),
    operands.map { (variable, value) ->
        InvocationOperand(blockOf(Declare(variable, value), variable), if (mayKeep) OperandMode.MayKeep else OperandMode.Read)
    },
    buildType { unit() },
)

/** An unmodelled read evaluates [receiver], has [effect] and yields an arbitrary [type] value. */
internal fun StmtConversionContext.readUnmodelled(
    type: TypeEmbedding, receiver: ExpEmbedding?, effect: Effect, mayWrite: Boolean = false,
): ExpEmbedding {
    val read = Invocation(
        InvocationTarget.Unmodelled(effect, mayWrite),
        listOfNotNull(receiver?.let { InvocationOperand(it, OperandMode.Read) }),
        buildType { unit() },
    )
    return blockOf(read, unconstrainedValue(type))
}

/**
 * A call of the opaque function object [receiver] with [args], whose result is a fresh value of [returnType]. The function
 * may keep the arguments except those at the indices [borrowed].
 */
internal fun StmtConversionContext.invokeFunctionValue(
    receiver: ExpEmbedding, args: List<ExpEmbedding>, borrowed: Set<Int>, returnType: TypeEmbedding,
): Invocation {
    val arguments = args.mapIndexed { index, arg ->
        InvocationOperand(arg, if (index in borrowed) OperandMode.Lend else OperandMode.MayKeep)
    }
    return Invocation(
        InvocationTarget.FunctionValue,
        listOf(InvocationOperand(receiver, OperandMode.Read)) + arguments,
        returnType,
        exceptionalExit(KotlinCondition.ExceptionSource.FUNCTION_OBJECT, Effect.Unknown).takeIf { mayThrow() },
    )
}
