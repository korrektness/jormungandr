/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.expression

import org.jetbrains.kotlin.formver.core.conversion.generated
import org.jetbrains.kotlin.formver.core.conversion.generatedElementStoreModes
import org.jetbrains.kotlin.formver.core.conversion.declaredModes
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
import org.jetbrains.kotlin.formver.core.linearization.OwnedPath
import org.jetbrains.kotlin.formver.uniqueness.plugin.OperandMode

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

    /**
     * An append of the second operand, a `Char` or a `String`, to the `StringBuilder` that is the first one, or with no second
     * operand a removal of every character. The builder is also the result. Only an owned builder tracks the update of its
     * contents: [receiverOwned] says whether the uniqueness checker finds it `Unique` before the update.
     */
    data class BuilderWrite(val receiverOwned: Boolean) : InvocationTarget

    /**
     * `fill` when [fills], else `copyInto`, on the array that is the first operand. The other operands are the arguments that
     * [parameters] names, in source order; the linearization supplies omitted bounds. `copyInto` returns its destination.
     * [primitive] is the class of a primitive array and `null` for `Array<T>`. A read of an array that is not owned gives
     * unknown elements, and a write to one is dropped: [arrayOwned] says whether the first operand is owned and
     * [destinationOwned] whether the destination of `copyInto` is. [arrayHeld] says that the first operand is a held array.
     * [mayThrow] says that the array written to may have a component type that excludes a value written.
     */
    data class ArrayBulkWrite(
        val fills: Boolean,
        val parameters: List<String>,
        val primitive: PrimitiveArrayEmbedding?,
        val arrayOwned: Boolean,
        val destinationOwned: Boolean,
        val arrayHeld: Boolean,
        val mayThrow: Boolean,
    ) : InvocationTarget {
        /** The operand among [operands] that is the argument for [parameter], or `null` when the call omits it. */
        fun argument(operands: List<InvocationOperand>, parameter: String): InvocationOperand? =
            parameters.indexOf(parameter).takeIf { it >= 0 }?.let { operands[1 + it] }
    }
}

/** Whether this is a formal parameter that takes a `@Held` array. */
internal val VariableEmbedding.isHeldFormal: Boolean
    get() = this is FirVariableEmbedding && isHeld

/**
 * What a call or a store may do with an operand, and the paths of the program that the uniqueness checker says the operand [denotes].
 * [denotes] is `null` where the checker gives no answer about the operand.
 */
data class OperandUse(val mode: OperandMode, val denotes: List<OwnedPath>?)

/** The operand [value] of a call or a store that may do with it what [mode] says. [denotes] is as in [OperandUse]. */
data class InvocationOperand(val value: ExpEmbedding, val mode: OperandMode, val denotes: List<OwnedPath>?) {
    constructor(value: ExpEmbedding, use: OperandUse) : this(value, use.mode, use.denotes)
}

/**
 * A call or a store that is linearized in the order that `LinearizationVisitor.visitInvocation` fixes.
 * [exit] is how the call leaves when it throws, and is `null` where no code can see that. Only the functions of this file
 * build one, each for one kind of [target].
 */
sealed interface Invocation : CallNode {
    val target: InvocationTarget
    val operands: List<InvocationOperand>
    val exit: ExpEmbedding?

    /** The operand that is also the result, or `null` where the result is none of them. */
    val returned: ExpEmbedding?
        get() = when (val target = target) {
            is InvocationTarget.BuilderWrite -> operands.first().value
            is InvocationTarget.ArrayBulkWrite -> target.argument(operands, "destination")?.value
            InvocationTarget.FunctionValue, is InvocationTarget.Method, is InvocationTarget.Unmodelled,
            is InvocationTarget.Write -> null
        }

    override fun children(): Sequence<ExpEmbedding> = operands.asSequence().map { it.value }
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitInvocation(this)
}

private data class BuiltInvocation(
    override val target: InvocationTarget,
    override val operands: List<InvocationOperand>,
    override val type: TypeEmbedding,
    override val exit: ExpEmbedding?,
) : Invocation

/** The call of the Viper method of this callable with [args], one for each formal argument. */
internal fun NonInlineCallable.invokeMethod(
    args: List<ExpEmbedding>,
    effect: Effect,
    exit: ExpEmbedding?,
    exactConstruction: Boolean = false,
    uses: List<OperandUse> = declaredModes(args.size).generated(),
): Invocation = BuiltInvocation(
    InvocationTarget.Method(this, exactConstruction, effect),
    args.zip(uses, ::InvocationOperand),
    callableType.returnType,
    exit,
)

/** The store of [value] by [target] into [receiver], with the [uses] of the two. */
internal fun writeProperty(
    receiver: ExpEmbedding, value: ExpEmbedding, target: InvocationTarget.PropertyWrite, uses: List<OperandUse>,
): Invocation = BuiltInvocation(target, listOf(receiver, value).zip(uses, ::InvocationOperand), buildType { unit() }, exit = null)

/** This store by [write] to a property, with [sharedAccess] as its relation to the shared state. */
internal fun Invocation.withSharedAccess(write: InvocationTarget.PropertyWrite, sharedAccess: SharedAccess?): Invocation =
    BuiltInvocation(write.copy(sharedAccess = sharedAccess), operands, type, exit)

/** The store of [value] by [target] to the element of [array] at [index], with the [uses] of the three. */
internal fun writeElement(
    array: ExpEmbedding, index: ExpEmbedding, value: ExpEmbedding, target: InvocationTarget.ElementWrite, exit: ExpEmbedding?,
    uses: List<OperandUse> = generatedElementStoreModes.generated(),
): Invocation = BuiltInvocation(
    target,
    listOf(array, index, value).zip(uses, ::InvocationOperand),
    buildType { unit() },
    exit,
)

/** A run of [target], code that the program does not show, with [operands]. */
internal fun invokeUnmodelled(
    target: InvocationTarget.Unmodelled, operands: List<InvocationOperand>, exit: ExpEmbedding?,
): Invocation = BuiltInvocation(target, operands, buildType { unit() }, exit)

/** A call of the opaque function object that is the first of [operands], whose result has [returnType]. */
internal fun invokeFunctionObject(operands: List<InvocationOperand>, returnType: TypeEmbedding, exit: ExpEmbedding?): Invocation =
    BuiltInvocation(InvocationTarget.FunctionValue, operands, returnType, exit)

/** The update by [target] of the `StringBuilder` that is the first of [operands]. */
internal fun writeBuilder(target: InvocationTarget.BuilderWrite, operands: List<InvocationOperand>, exit: ExpEmbedding?): Invocation =
    BuiltInvocation(target, operands, operands.first().value.type, exit)

/** `fill` or `copyInto` by [target], on the array that is the first of [operands] with the arguments that follow it. */
internal fun writeArrayBulk(
    target: InvocationTarget.ArrayBulkWrite, operands: List<InvocationOperand>, exit: ExpEmbedding?,
): Invocation =
    BuiltInvocation(target, operands, target.argument(operands, "destination")?.value?.type ?: buildType { unit() }, exit)
