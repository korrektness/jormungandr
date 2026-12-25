/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.expression

import org.jetbrains.kotlin.formver.core.embeddings.ExpVisitor
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineCallable
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding

/** What an [Invocation] runs. */
sealed interface InvocationTarget {
    /** An opaque function object, which is the first operand. It may write to every argument. */
    data object FunctionValue : InvocationTarget

    /**
     * A callable with a Viper method, whose formal arguments the operands match by position. [exactConstruction] says that
     * the call creates an object of exactly the class it returns. A call that [keepsSharedState] changes no property or
     * array element of an object that the function does not own before the call.
     */
    data class Method(
        val callable: NonInlineCallable, val exactConstruction: Boolean, val keepsSharedState: Boolean,
    ) : InvocationTarget

    /**
     * Code that the program does not show and that has no Viper method. It may write to each [OperandMode.Lend] operand,
     * and may keep each [OperandMode.MayKeep] one, which the caller no longer owns. [sharedState] describes what it
     * preserves. [mayWrite] says that the call is not known to be free of effects. The invocation has no value.
     */
    data class Unmodelled(val sharedState: UnmodelledSharedState, val mayWrite: Boolean = false) : InvocationTarget
}

/** What unmodelled code may change about objects the caller does not own. */
enum class UnmodelledSharedState {
    /** Any shared property or array element can change. */
    Forget,

    /** Only library objects can change. Operands after the receiver are shared before the library runs. */
    Library,

    /** No shared facts change. */
    Preserve,
}

/** What a callee may do with the object that an operand of an [Invocation] gives it. */
enum class OperandMode {
    /** The call forgets nothing about the object as an owned one, and does not reject another owner of it. */
    Read,

    /** The callee may write to the object and keep it. */
    MayKeep,

    /** The callee may write to the object, and does not keep it. */
    Lend,

    /** The callee takes ownership of the object. */
    Give,

    /** The callee owns the object until it returns. */
    LendOwned,
}

/** What a callee may do with the argument that it takes for this formal parameter. */
private val VariableEmbedding.operandMode: OperandMode
    get() = when {
        isUnused || isHeldFormal -> OperandMode.Read
        isUnique -> if (isBorrowed) OperandMode.LendOwned else OperandMode.Give
        isBorrowed -> OperandMode.Lend
        else -> OperandMode.MayKeep
    }

/** Whether this is a formal parameter that takes a `@Held` array. */
internal val VariableEmbedding.isHeldFormal: Boolean
    get() = this is FirVariableEmbedding && isHeld

data class InvocationOperand(val value: ExpEmbedding, val mode: OperandMode)

/**
 * A call that is linearized in the order that `LinearizationVisitor.visitInvocation` fixes.
 * [exit] is how the call leaves when it throws, and is `null` where no code can see that.
 */
data class Invocation(
    val target: InvocationTarget,
    val operands: List<InvocationOperand>,
    override val type: TypeEmbedding,
    val exit: ExpEmbedding? = null,
) : CallNode {
    override fun children(): Sequence<ExpEmbedding> = operands.asSequence().map { it.value }
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitInvocation(this)
}

/** The call of the Viper method of this callable with [args], one for each formal argument. */
internal fun NonInlineCallable.invokeMethod(
    args: List<ExpEmbedding>,
    exit: ExpEmbedding? = null,
    exactConstruction: Boolean = false,
    keepsSharedState: Boolean = false,
): Invocation = Invocation(
    InvocationTarget.Method(this, exactConstruction, keepsSharedState),
    args.zip(formalArgs) { arg, formal -> InvocationOperand(arg, formal.operandMode) },
    callableType.returnType,
    exit,
)
