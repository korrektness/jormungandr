/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.expression

import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.formver.core.conversion.AccessPolicy
import org.jetbrains.kotlin.formver.core.conversion.Effect
import org.jetbrains.kotlin.formver.core.conversion.Evidence
import org.jetbrains.kotlin.formver.core.conversion.SharedAccess
import org.jetbrains.kotlin.formver.core.embeddings.ExpVisitor
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineCallable
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType

/** What an [Invocation] runs. */
sealed interface InvocationTarget {
    /** An opaque function object, which is the first operand. It may write to every argument. */
    data object FunctionValue : InvocationTarget

    /**
     * A callable with a Viper method, whose formal arguments the operands match by position. [exactConstruction] says that
     * the call creates an object of exactly the class it returns. [effect] is what the call site shows;
     * the callee's `changes` clause and `ChangesClauses.changesNothing` may show more.
     */
    data class Method(
        val callable: NonInlineCallable, val exactConstruction: Boolean, val effect: Effect,
    ) : InvocationTarget

    /**
     * Code that the program does not show and that has no Viper method. It may write to each [OperandMode.Lend] operand,
     * and may keep each [OperandMode.MayKeep] one, which the caller no longer owns. With [Evidence.LIBRARY_CODE], the operands
     * after the receiver are shared before the code runs. With [Evidence.GENERATED_COMPARISON], what the shared state says about every
     * operand becomes unknown. [mayWrite] says that the call is not known to be free of effects.
     * The invocation has no value.
     */
    data class Unmodelled(val effect: Effect, val mayWrite: Boolean = false) : InvocationTarget

    /**
     * A store into the object that is the first operand. The stored value is the last operand. The invocation has no value.
     * [receiverOwned] says whether the uniqueness checker finds that object `Unique` before the store.
     */
    sealed interface Write : InvocationTarget {
        val receiverOwned: Boolean
    }

    /**
     * A store to the backing field [field]. A [constructionWrite] initializes it. [sharedAccess] says how the write relates to
     * the shared state, or is `null` when it does not.
     */
    data class PropertyWrite(
        val field: FieldEmbedding,
        override val receiverOwned: Boolean,
        val constructionWrite: Boolean = false,
        val sharedAccess: SharedAccess? = null,
    ) : Write {
        /**
         * Whether the write leaves the field itself as it is: the field's access follows receiver uniqueness and the receiver is
         * not owned. This holds on `@Manual` classes too, since the checker decides ownership there as well. Reads through such a
         * receiver keep direct field access on `@Manual` classes, so they still need the predicate the user unfolded.
         */
        val dropsWrite: Boolean
            get() = this.field.accessPolicy == AccessPolicy.BY_RECEIVER_UNIQUENESS && !receiverOwned && !constructionWrite
    }

    /**
     * A store to an element of an array of class [arrayClass], or of an `Array<T>` when that is `null`. The operands are the array,
     * the index and the value. Only an owned array tracks the update of its contents. With [pointwise] the contents become a
     * fresh sequence described by its length, the written element and the unchanged others. [sourceValue] is the expression
     * whose ownership the store consumes, even when the value operand reads a temporary that holds what it evaluated to.
     * [markedHolder] is the property that holds the array, when it belongs to a class with an owner mark. [mayThrow] says
     * that the array may have a component type that excludes the value.
     */
    data class ElementWrite(
        val arrayClass: PrimitiveArrayEmbedding?,
        override val receiverOwned: Boolean,
        val sourceValue: ExpEmbedding,
        val arraySymbol: FirBasedSymbol<*>? = null,
        val pointwise: Boolean = false,
        val held: Boolean = false,
        val markedHolder: FirPropertySymbol? = null,
        val mayThrow: Boolean = false,
    ) : Write
}

/** What a callee or a store may do with the object that an operand of an [Invocation] gives it. */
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
 * A call or a store that is linearized in the order that `LinearizationVisitor.visitInvocation` fixes.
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
    effect: Effect,
    exit: ExpEmbedding? = null,
    exactConstruction: Boolean = false,
): Invocation = Invocation(
    InvocationTarget.Method(this, exactConstruction, effect),
    args.zip(formalArgs) { arg, formal -> InvocationOperand(arg, formal.operandMode) },
    callableType.returnType,
    exit,
)

/** The store of [value] by [target] into [receiver], which takes ownership of it when an owned object keeps it as `@Unique`. */
internal fun writeProperty(receiver: ExpEmbedding, value: ExpEmbedding, target: InvocationTarget.PropertyWrite): Invocation {
    val mode = if (target.receiverOwned && target.field.isUnique) OperandMode.Give else OperandMode.MayKeep
    return Invocation(
        target, listOf(InvocationOperand(receiver, OperandMode.Read), InvocationOperand(value, mode)), buildType { unit() },
    )
}

/** The store of [value] by [target] to the element of [array] at [index]. */
internal fun writeElement(
    array: ExpEmbedding, index: ExpEmbedding, value: ExpEmbedding, target: InvocationTarget.ElementWrite, exit: ExpEmbedding? = null,
): Invocation = Invocation(
    target,
    listOf(
        InvocationOperand(array, OperandMode.Read), InvocationOperand(index, OperandMode.Read),
        InvocationOperand(value, OperandMode.MayKeep),
    ),
    buildType { unit() },
    exit,
)
