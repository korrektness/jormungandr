/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.expression

import org.jetbrains.kotlin.formver.core.embeddings.ExpVisitor
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding

/** What an [Invocation] runs. */
sealed interface InvocationTarget {
    /** An opaque function object, which is the first operand. It may write to every argument. */
    data object FunctionValue : InvocationTarget
}

/** What a callee may do with the object that an operand of an [Invocation] gives it. */
enum class OperandMode {
    /** The call forgets nothing about the object as an owned one, and does not reject another owner of it. */
    Read,

    /** The callee may write to the object and keep it. */
    MayKeep,

    /** The callee may write to the object, and does not keep it. */
    Lend,
}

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
