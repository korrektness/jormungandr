package org.jetbrains.kotlin.formver.core.linearization

import org.jetbrains.kotlin.formver.core.conversion.sharesConstructed
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.NothingTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.viper.ast.Exp

/** Whether [this] produces a value whose unique predicate the caller receives. */
internal fun ExpEmbedding.isFreshUnique(): Boolean = when (val exp = ignoringCastsAndMetaNodes()) {
    is Invocation -> when (val target = exp.target) {
        is InvocationTarget.Method -> target.callable.callableType.returnsUnique && !target.callable.sharesConstructed
        InvocationTarget.FunctionValue, is InvocationTarget.Unmodelled, is InvocationTarget.Write, is InvocationTarget.BuilderWrite, is InvocationTarget.ArrayBulkWrite -> false
    }
    is FunctionCall -> exp.function.callableType.returnsUnique
    is NullLit, is CollectionListAllocation, is UnconstrainedOwnedValue -> true
    is ArrayCopy -> true
    is RepresentationObserverCall, is InlineCall, is PureCallbackApplication, is LemmaCall,
    is OpaqueExpression, is ObjectEquality -> false
    is Assign, is BindOwnedField -> false
    is ForgetNode, is PlainNode -> false
}

/**
 * Whether [this] yields a fresh unique value on every path: a fresh unique value itself, the result of an inline call
 * whose callee returns `@Unique`, or a block or conditional whose completing arms end in such values. A shared block
 * or conditional has already run, so it does not.
 */
internal fun ExpEmbedding.yieldsFreshUnique(): Boolean = when (val exp = ignoringCastsAndMetaNodes()) {
    is If -> !isShared() && exp.thenBranch.armYieldsFreshUnique() && exp.elseBranch.armYieldsFreshUnique()
    is Block -> !isShared() && exp.exps.lastOrNull()?.yieldsFreshUnique() ?: false
    is InlineCall -> exp.returnsUnique
    else -> exp.isFreshUnique()
}

/** Whether [this] is a [Shared] expression under casts and meta nodes. */
internal fun ExpEmbedding.isShared(): Boolean = when (this) {
    is Shared -> true
    is WithPosition -> inner.isShared()
    is SharingContext -> inner.isShared()
    is Cast -> inner.isShared()
    is CheckedCast -> inner.isShared()
    is InhaleInvariants -> exp.isShared()
    else -> false
}

private fun CallNode.returnsNothing(): Boolean = type.pretype == NothingTypeEmbedding && !type.flags.nullable

internal fun ExpEmbedding.hasNothingCallArm(): Boolean = when (val exp = ignoringCastsAndMetaNodes()) {
    is If -> exp.thenBranch.hasNothingCallArm() || exp.elseBranch.hasNothingCallArm()
    is Block -> exp.exps.lastOrNull()?.hasNothingCallArm() ?: false
    is Invocation -> when (exp.target) {
        is InvocationTarget.Method -> exp.returnsNothing()
        InvocationTarget.FunctionValue, is InvocationTarget.Unmodelled, is InvocationTarget.Write, is InvocationTarget.BuilderWrite, is InvocationTarget.ArrayBulkWrite -> false
    }
    is FunctionCall, is InlineCall -> exp.returnsNothing()
    is RepresentationObserverCall, is PureCallbackApplication, is LemmaCall, is OpaqueExpression,
    is ObjectEquality -> false
    is WriteNode, is ForgetNode, is PlainNode -> false
}

private fun ExpEmbedding.endsAbnormally(): Boolean = when (val exp = ignoringCastsAndMetaNodes()) {
    is Unreachable, is Goto, is UnmatchedWhen -> true
    is Block -> exp.exps.lastOrNull()?.endsAbnormally() ?: false
    else -> false
}

private fun ExpEmbedding.armYieldsFreshUnique(): Boolean = endsAbnormally() || yieldsFreshUnique()

/** [this], which [yieldsFreshUnique], with each value it yields moved into [target]. */
internal fun ExpEmbedding.movedInto(target: VariableEmbedding): ExpEmbedding = when (val exp = ignoringCastsAndMetaNodes()) {
    is If -> If(exp.condition, exp.thenBranch.moveArmInto(target), exp.elseBranch.moveArmInto(target), buildType { unit() })
    is Block -> Block { addAll(exp.exps.dropLast(1)); add(exp.exps.last().movedInto(target)) }
    else -> Assign(target, this, targetOwned = true)
}

private fun ExpEmbedding.moveArmInto(target: VariableEmbedding): ExpEmbedding =
    if (endsAbnormally()) this else movedInto(target)

/**
 * Prepares a move out of [value] before it is linearized: when [value] is a held path, folds what can be folded under
 * it, keeping its holes, and returns it.
 * [targetOwned] is `null` when the store is not a move in the source.
 */
internal fun LinearizationContext.moveSource(value: ExpEmbedding, targetOwned: Boolean?): OwnedPath? {
    val state = foldState ?: return null
    if (targetOwned == null) return null
    val path = value.ownedPath()?.takeIf { state.holds(it) } ?: return null
    if (targetOwned) state.tidy(this, path)
    return path
}

/**
 * Completes a move of [value] into [target] after the store. An owned target takes the predicate of [source] or of
 * a fresh unique value; otherwise the predicate of [source] is leaked. [stored] is what [value] evaluated to,
 * and [denoted] are the objects it may be.
 * [operands] are as for [forgetYieldedOwned].
 */
internal fun LinearizationContext.finishMove(
    value: ExpEmbedding,
    source: OwnedPath?,
    targetOwned: Boolean?,
    target: OwnedPath?,
    stored: Exp?,
    denoted: List<DenotedObject>,
    operands: List<ExpEmbedding> = listOf(value),
) {
    val state = foldState ?: return
    if (targetOwned == false) state.share(denoted)
    if (targetOwned == true && source == null) state.recordUnheldTransfer(denoted)
    when {
        targetOwned != true || target == null ->
            if (source != null) {
                forgetReassigned(listOf(value), operands)
                state.release(this, source)
            } else {
                shareYieldedOwned(value, operands)
                if (targetOwned == false && stored != null) shareNewObject(value, stored)
            }
        source != null -> state.transfer(this, source, target)
        value.isFreshUnique() -> {
            val from = state.trackedClass(value.ignoringCastsAndMetaNodes().type)
            val to = state.trackedClass(target.fields.lastOrNull()?.type ?: target.root.type)
            val changesPresentation = from != to && to?.let(typeResolver::isFamilyView) == true
            if (from != null && to != null && changesPresentation) {
                state.transferFamily(this, from, to, target)
            }
            state.acquire(this, target)
        }
        else -> {
            shareYieldedOwned(value, operands)
            state.releaseOverwritten(this, target)
        }
    }
    if (targetOwned == true && target != null) state.replace(target)
}

/** Completes the move of [value] into the return variable [result], and gives it up when the caller does not own it. */
internal fun LinearizationContext.finishReturn(value: ExpEmbedding, source: OwnedPath?, result: VariableEmbedding) {
    val state = foldState ?: return
    val shared = state.sharesResult(result)
    val holdsNothing = shared && (value.ignoringCastsAndMetaNodes() is NullLit || value.isNewObject())
    finishMove(value, source, targetOwned = !holdsNothing, OwnedPath(result), result.toViperExp(this), denotedObjects(value))
    if (shared) state.release(this, OwnedPath(result))
}
