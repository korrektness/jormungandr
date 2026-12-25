/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.expression

import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.formver.core.conversion.ReturnTarget
import org.jetbrains.kotlin.formver.core.embeddings.ExpVisitor
import org.jetbrains.kotlin.formver.core.embeddings.LabelEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.LabelLink
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignatureWithContract
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineCallable
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.linearization.OwnedPath
import org.jetbrains.kotlin.formver.core.linearization.OwnedShape
import org.jetbrains.kotlin.formver.core.linearization.ownedPath
import org.jetbrains.kotlin.formver.viper.SymbolicName

private data class BlockImpl(override val exps: List<ExpEmbedding>) : Block

fun blockOf(vararg exps: ExpEmbedding): Block = BlockImpl(exps.toList())

fun List<ExpEmbedding>.toBlock(): Block = BlockImpl(this)

fun Block(actions: MutableList<ExpEmbedding>.() -> Unit): Block = BlockImpl(buildList {
    actions()
})

sealed interface Block : ExpEmbedding {
    val exps: List<ExpEmbedding>
    override val type: TypeEmbedding
        get() = exps.lastOrNull()?.type ?: buildType { unit() }

    override fun children(): Sequence<ExpEmbedding> = exps.asSequence()
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitBlock(this)
}

/**
 * [finalizer] runs on every completion of [body], which then continues: an exception, which enters at [exceptionEntry],
 * by [exceptionalExit]; resource exhaustion by [exhaustionExit]; any other jump to its target. A jump to [exhaustion]
 * raises resource exhaustion in [body]; no label is placed for it.
 */
data class TryFinally(
    val body: ExpEmbedding,
    val finalizer: ExpEmbedding,
    val exceptionalExit: ExpEmbedding,
    val exhaustionExit: ExpEmbedding,
    val exceptionEntry: LabelEmbedding,
    val exhaustion: LabelLink,
    val finalEntry: LabelEmbedding,
) : ExpEmbedding {
    override val type: TypeEmbedding = body.type
    override fun children(): Sequence<ExpEmbedding> = sequenceOf(body, finalizer, exceptionalExit, exhaustionExit)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitTryFinally(this)
}

data class If(
    val condition: ExpEmbedding,
    val thenBranch: ExpEmbedding,
    val elseBranch: ExpEmbedding,
    override val type: TypeEmbedding
) :
    ExpEmbedding {

    override fun children(): Sequence<ExpEmbedding> = sequenceOf(condition, thenBranch, elseBranch)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitIf(this)
}

/**
 * [headShapes] are the shapes of the variables in scope that the uniqueness checker finds `Unique` at the loop head and
 * that the loop uses, [framedShapes] those of the ones it does not use, which are kept outside the loop, and
 * [exitShapes] the shapes after the loop of the ones it uses. After the loop, [invariants] are asserted where
 * [exitGuard] holds, or everywhere when it is null. When [condition] has side effects, they are asserted only on the
 * exits where it held, those by `break`; at the exit where it fails they held before it was evaluated.
 * [unchangedContents] are arrays among the roots of [headShapes] that the loop only reads: the invariant says that
 * their contents are those they held at [entryLabelName], placed before the head.
 */
data class While(
    val condition: ExpEmbedding,
    val body: ExpEmbedding,
    val breakLabelName: SymbolicName,
    val continueLabelName: SymbolicName,
    val invariants: List<ExpEmbedding>,
    val headShapes: List<OwnedShape> = emptyList(),
    val framedShapes: List<OwnedShape> = emptyList(),
    val exitShapes: List<OwnedShape> = emptyList(),
    val exitGuard: ExpEmbedding? = null,
    /** The loop's termination measure, which each iteration must decrease; `null` when it has none. */
    val variant: LoopVariant? = null,
    val entryLabelName: SymbolicName? = null,
    val unchangedContents: List<VariableEmbedding> = emptyList(),
) : ExpEmbedding {
    override val type: TypeEmbedding = buildType { unit() }

    val continueLabel = LabelEmbedding(continueLabelName, invariants)
    val breakLabel = LabelEmbedding(breakLabelName)

    override fun children(): Sequence<ExpEmbedding> = sequenceOf(condition, body)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitWhile(this)
}

/**
 * The [measures] of the variant of the loop at [source], and the builtin `Int` variables that hold them at the start of
 * an iteration.
 */
data class LoopVariant(val measures: List<ExpEmbedding>, val saved: List<VariableEmbedding>, val source: KtSourceElement?)

/**
 * This expression and every expression in it, including the expressions whose invariants are inhaled, which
 * [ExpEmbedding.children] leaves out. The invariants of loops are not included.
 */
fun ExpEmbedding.subtree(): Sequence<ExpEmbedding> = sequence {
    val exp = this@subtree
    yield(exp)
    val leftOut = if (exp is InhaleInvariants) sequenceOf(exp.exp) else emptySequence()
    (leftOut + exp.children()).forEach { yieldAll(it.subtree()) }
}

/** The variables declared in this expression. */
fun ExpEmbedding.declaredVariables(): List<VariableEmbedding> = subtree().filterIsInstance<Declare>().map { it.variable }.toList()

/** The names of the labels placed in this expression. */
fun ExpEmbedding.placedLabels(): Set<SymbolicName> = subtree().flatMap {
    when (it) {
        is While -> listOfNotNull(it.entryLabelName, it.continueLabelName, it.breakLabelName).asSequence()
        is LabelExp -> sequenceOf(it.label.name)
        is GotoChainNode -> listOfNotNull(it.label?.name).asSequence()
        is FunctionExp -> sequenceOf(it.returnLabel.name)
        is TryFinally -> sequenceOf(it.exceptionEntry.name, it.finalEntry.name)
        else -> emptySequence()
    }
}.toSet()

/**
 * The names of the variables this expression uses. A loop in it uses the owned roots it holds, which include those its
 * invariants read.
 */
fun ExpEmbedding.usedVariableNames(): Set<SymbolicName> = subtree().flatMap {
    when (it) {
        is VariableEmbedding -> sequenceOf(it.name)
        is While -> it.headShapes.asSequence().map { shape -> shape.root.name }
        else -> emptySequence()
    }
}.toSet()

data class Goto(val target: LabelLink) : ExpEmbedding {
    override val type: TypeEmbedding = buildType { nothing() }

    override fun <R> accept(v: ExpVisitor<R>): R = v.visitGoto(this)
}

// Using this name to avoid clashes with all our other `Label` types.
data class LabelExp(val label: LabelEmbedding) : ExpEmbedding {
    override val type: TypeEmbedding = buildType { unit() }

    override fun <R> accept(v: ExpVisitor<R>): R = v.visitLabelExp(this)
}

/**
 * An expression that optionally has a label and that uses a goto to exit.
 *
 * The result of the intermediate expression is stored.
 */
data class GotoChainNode(val label: LabelEmbedding?, val exp: ExpEmbedding, val next: LabelLink) :
    ExpEmbedding {
    override val type: TypeEmbedding = exp.type

    override fun children(): Sequence<ExpEmbedding> = sequenceOf(exp)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitGotoChainNode(this)
}

data class NonDeterministically(val exp: ExpEmbedding) : ExpEmbedding {
    override val type: TypeEmbedding = buildType { unit() }

    override fun children(): Sequence<ExpEmbedding> = sequenceOf(exp)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitNonDeterministically(this)
}

/**
 * Note: this is always a *real* Viper method call. A call that [keepsSharedState] changes no property or array element of
 * an object that the function does not own before the call.
 */
data class MethodCall(
    val method: NonInlineCallable,
    val args: List<ExpEmbedding>,
    val exceptionalExit: ExpEmbedding? = null,
    val exactConstruction: Boolean = false,
    val keepsSharedState: Boolean = false,
) : ExpEmbedding {
    override val type: TypeEmbedding = method.callableType.returnType

    override fun children(): Sequence<ExpEmbedding> = args.asSequence()
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitMethodCall(this)
}

/**
 * A call of a `@Pure` function. [ownedArguments] says for the arguments by position whether the uniqueness checker
 * finds them `Unique` before the call. It has no entry where the checker has not been asked.
 */
data class FunctionCall(
    val function: NonInlineCallable, val args: List<ExpEmbedding>, val ownedArguments: Map<Int, Boolean> = emptyMap(),
) : ExpEmbedding {
    override val type: TypeEmbedding = function.callableType.returnType

    override fun <R> accept(v: ExpVisitor<R>): R =
        v.visitFunctionCall(this)

    override fun children(): Sequence<ExpEmbedding> = args.asSequence()
}

/**
 * A call of an opaque function object. Its result is a fresh value of [type], and it may write to every owned
 * argument. The function may keep the arguments except those at the indices [borrowed].
 */
data class InvokeFunctionObject(
    val receiver: ExpEmbedding,
    val args: List<ExpEmbedding>,
    val borrowed: Set<Int>,
    override val type: TypeEmbedding,
    val exceptionalExit: ExpEmbedding? = null,
) :
    ExpEmbedding {

    override fun children(): Sequence<ExpEmbedding> = sequenceOf(receiver) + args.asSequence()
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitInvokeFunctionObject(this)
}

data class FunctionExp(
    val signature: NamedFunctionSignatureWithContract?,
    val body: ExpEmbedding,
    val returnLabel: LabelEmbedding
) :
    ExpEmbedding {
    override val type: TypeEmbedding = body.type

    override fun children(): Sequence<ExpEmbedding> = sequenceOf(body)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitFunctionExp(this)
}

/** How a parameter of an inlined body holds the predicate of its argument while the body runs. */
enum class BindingMode {
    /** A `@Unique` parameter: the body takes the predicate, and what it leaves of it is leaked at exit. */
    Consumed,

    /**
     * The body owns the argument and hands it back folded: a `@Unique @Borrowed` parameter, or a `@Borrowed` one
     * whose argument the caller owns.
     */
    Borrowed,

    /** The body owns nothing through the parameter, and the caller's predicate, if any, is leaked at entry. */
    Released,
}

/**
 * The parameter [root] of an inlined body, declared as [formal], bound to [variable], which stands for [argument] at
 * the call. [root] is `null` for a dispatch receiver.
 */
data class RootBinding(
    val root: FirBasedSymbol<*>?,
    val formal: VariableEmbedding,
    val variable: VariableEmbedding,
    val argument: ExpEmbedding,
    val mode: BindingMode,
    val familyUpcast: Boolean = false,
) {
    /** The caller's path that [variable] takes from the caller for a borrowing body and hands back on exit. */
    val retainedPath: OwnedPath?
        get() = argument.ownedPath()?.takeIf { mode == BindingMode.Borrowed && (it.fields.isNotEmpty() || familyUpcast) }
}

/**
 * A body inlined at a call: [declarations] store the arguments that are not variables, [body] runs with its parameters
 * bound by [bindings], and the call's value is [result], which reads [returnVariable]. When [returnsUnique], the
 * caller receives the predicate of [returnVariable]. With [abandonConstructionOnExit], a jump out of [body] also
 * discards any partially constructed result rather than folding it.
 */
data class InlineCall(
    val bindings: List<RootBinding>,
    val declarations: List<Declare>,
    val body: FunctionExp,
    val returnVariable: VariableEmbedding,
    val result: ExpEmbedding,
    val returnsUnique: Boolean,
    val abandonConstructionOnExit: Boolean = false,
) : ExpEmbedding {
    override val type: TypeEmbedding = result.type

    override fun children(): Sequence<ExpEmbedding> = declarations.asSequence() + sequenceOf(body, result)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitInlineCall(this)
}

data class Elvis(val left: ExpEmbedding, val right: ExpEmbedding, override val type: TypeEmbedding) :
    ExpEmbedding {

    override fun children(): Sequence<ExpEmbedding> = sequenceOf(left, right)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitElvis(this)
}

data class Return(
    val returnExp: ExpEmbedding, val target: ReturnTarget
) : ExpEmbedding {
    override val type = buildType { nothing() }

    override fun <R> accept(v: ExpVisitor<R>): R = v.visitReturn(this)

    override fun children(): Sequence<ExpEmbedding> = sequenceOf(returnExp)
}
