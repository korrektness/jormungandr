package org.jetbrains.kotlin.formver.core.linearization

import org.jetbrains.kotlin.formver.core.conversion.keepsSharedState
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.formver.common.FoldOwnershipCondition
import org.jetbrains.kotlin.formver.common.FoldOwnershipRule
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.asPosition
import org.jetbrains.kotlin.formver.core.embeddings.*
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.viper.ast.PermExp
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Stmt

/**
 * Gives up the unique predicate of a root of class type a lambda value captures, whatever share of it is held.
 * A root the fold state does not hold owns nothing, and its value may equal that of a held root in the encoding, so
 * nothing is given up for it. The fold state tracks a borrowed view under its source, so a view is given up here.
 */
internal fun LinearizationContext.shareCapturedRoot(lambda: LambdaExp, symbol: FirBasedSymbol<*>, root: ExpEmbedding) {
    val cls = (root.type.pretype as? ClassTypeEmbedding)?.takeUnless { with(typeResolver) { it.isManual } } ?: return
    val variable = root.ignoringCastsAndMetaNodes() as? VariableEmbedding
        ?: throw UnsupportedFeatureException(
            lambda.function.source, "a lambda value that captures '${(symbol as? FirVariableSymbol<*>)?.name ?: "this"}', which is not bound to a variable"
        )
    foldState?.let { state ->
        val path = OwnedPath(variable)
        if (state.holds(path)) {
            state.close(this, path)
            state.release(this, path)
        } else if (variable.viewSource == null) return
    }
    if (variable.viewSource != null) forgetForOwned()
    val pos = source.asPosition
    val receiver = listOf(variable.toViperExp(this))
    val held = PermExp.CurrentPredicatePerm(cls.uniquePredicateName, receiver, pos)
    addStatement { Stmt.Exhale(Exp.PredicateAccess(cls.uniquePredicateName, receiver, held, pos), pos) }
}

internal fun <R> LinearizationContext.withFoldStateRestored(action: LinearizationContext.() -> R): R {
    val state = foldState ?: return action()
    val entry = state.snapshot()
    val result = action()
    state.restore(state.join(this, state.snapshot(), entry))
    return result
}

/**
 * Fails when one of [invariants] reads through a root that one of [shapes] holds open around a hole: such a read
 * needs the root's predicate folded.
 */
internal fun LinearizationContext.requireFoldedReads(invariants: List<ExpEmbedding>, shapes: List<OwnedShape>) {
    val open = shapes.filter { it.holes.isNotEmpty() }.associateBy { it.root.name }
    if (open.isEmpty()) return
    fun ExpEmbedding.openRead(): OwnedPath? = when (this) {
        is FieldAccess -> receiver.ownedPath()?.takeIf { receiverOwned && it.root.name in open }
        is UniqueValAccess -> receiver.ownedPath()?.takeIf { receiverOwned && it.root.name in open }
        is FunctionCall -> args.withIndex().firstNotNullOfOrNull { (index, arg) ->
            val reads = function.formalArgs[index].isUnique ||
                ownedArguments[index] == true && index in typeResolver.pictures.readsOf(function.name)
            arg.ownedPath()?.takeIf { reads && it.root.name in open }
        }
        is RepresentationObserverCall, is Invocation, is InlineCall, is PureCallbackApplication,
        is LemmaCall, is OpaqueExpression, is ObjectEquality -> null
        is WriteNode, is ForgetNode, is PlainNode -> null
    } ?: children().firstNotNullOfOrNull { it.openRead() }
    val read = invariants.firstNotNullOfOrNull { it.openRead() } ?: return
    val shape = open.getValue(read.root.name)
    val hole = OwnedPath(shape.root, shape.holes.first())
    throw FoldStateException(
        source,
        FoldOwnershipCondition(FoldOwnershipRule.LOOP_INVARIANT_HOLE, read.toConversionPath(), hole.toConversionPath()),
    )
}

/** Whether [this] node itself forgets everything that the columns hold, apart from a call, which makes a loop condition impure. */
internal fun ExpEmbedding.forgetsColumns(): Boolean = when (this) {
    is ForgetSharedState, is ForgettingRead -> true
    is Invocation -> target.let { it is InvocationTarget.Unmodelled && !it.effect.keepsSharedState }
    is FunctionCall, is RepresentationObserverCall, is InlineCall, is PureCallbackApplication,
    is LemmaCall, is OpaqueExpression, is ObjectEquality -> false
    is WriteNode, is PlainNode -> false
}

/** Establishes the class laws of each object that the function owns and the value of [exp] may be. */
internal fun LinearizationContext.establishLaws(exp: ExpEmbedding) {
    val state = foldState ?: return
    exp.denotedPaths(state) { true }.distinct().toList().forEach { state.establishLaws(this, it) }
}

/** Establishes the laws of the object that holds that [array] denotes, before other code reads that array. */
internal fun LinearizationContext.establishHolderLaws(array: InvocationOperand) {
    val state = foldState ?: return
    objectsOf(array).map { it.path }.filter { it.fields.isNotEmpty() }.distinct().forEach { path ->
        state.establishLaws(this, path.fields.dropLast(1).fold(OwnedPath(path.root)) { parent, step -> parent + step })
    }
}

/**
 * Assumes that the columns hold the properties of the object that [exp], if it [isNewObject], has just evaluated to as [value].
 * It becomes a shared object here, and no code has named it as one before, so nothing is known of its entries.
 */
internal fun LinearizationContext.shareNewObject(exp: ExpEmbedding, value: Exp) {
    val constructed = exp.newObjectClass() ?: return
    val pos = source.asPosition
    val columns = typeResolver.sharedColumns
    val chain = generateSequence(constructed, typeResolver::superClass).toList()
    chain.forEachIndexed { depth, cls ->
        for (field in typeResolver.lookupClassBackingFields(cls.name).filter(columns::tracks)) {
            val stored = chain.take(depth + 1).foldRight<ClassTypeEmbedding, Exp>(Exp.FieldAccess(value, field.toViper(), pos)) { holder, read ->
                Exp.Unfolding(hierarchyPredicateAccess(value, holder, source), read, pos)
            }
            addStatement { Stmt.Inhale(Exp.EqCmp(columns.stored(value, field, pos), stored, pos), pos) }
        }
    }
}

/**
 * Rejects a call or a store that may keep [objects] where one of them may have another owner by now. The kept
 * reference and that owner would name one object, so a write through either would leave facts about the other stale.
 */
internal fun LinearizationContext.checkNoOtherOwner(objects: List<DenotedObject>) {
    val state = foldState ?: return
    objects.firstOrNull(state::mayHaveOtherOwner)?.let { rejectOperand(FoldOwnershipRule.MOVED_OPERAND, it) }
}

/**
 * Rejects a call that takes [objects] as owned ones where one of them may have another owner, or other code may keep one, since a
 * later operand ran.
 */
internal fun LinearizationContext.checkStillOwned(objects: List<DenotedObject>) {
    val state = foldState ?: return
    objects.firstOrNull(state::mayBeShared)?.let { rejectOperand(FoldOwnershipRule.SHARED_OPERAND, it) }
    checkNoOtherOwner(objects)
}

internal fun LinearizationContext.rejectOperand(rule: FoldOwnershipRule, operand: DenotedObject): Nothing =
    throw FoldStateException(source, FoldOwnershipCondition(rule, operand.path.toConversionPath()))

/**
 * Accounts for a write to one of [objects] as a shared object. Where the function has moved one to another path since it was read, it
 * still owns the object there, and the write may change what that path holds.
 */
internal fun LinearizationContext.forgetIfMoved(objects: List<DenotedObject>) {
    val state = foldState ?: return
    if (objects.any { state.placesAfterMove(it) != null }) forgetOwned(objects)
}

/**
 * Accounts for code without a contract that may write to every one of [objects] that the function owns and lends to it: the
 * function keeps their predicates with fresh values under them, as after a call with no postcondition. Where one of [objects]
 * may have moved, this holds for every path that may hold it now.
 */
internal fun LinearizationContext.forgetOwned(objects: List<DenotedObject>) {
    val state = foldState ?: return
    val paths = objects.flatMap { state.placesAfterMove(it) ?: listOf(it.path) }.outermost()
    val held = paths.filter { isInScope(it.root) && state.holds(it) }.distinct()
    for (path in held) {
        if (state.isConstructionRoot(path)) state.tidy(this, path) else state.close(this, path)
    }
    for (path in held) state.refresh(this, path)
    state.lend(held)
}

/** Gives up every one of [objects] that the function owns: other code may keep each of them from here on. */
internal fun LinearizationContext.giveUp(objects: List<DenotedObject>) {
    val state = foldState ?: return
    for (path in objects.map { it.path }.outermost().distinct()) {
        if (isInScope(path.root) && state.holds(path)) state.release(this, path)
    }
}

/** These paths without those below another one of them. */
private fun List<OwnedPath>.outermost(): List<OwnedPath> = filter { path ->
    none { it.root.name == path.root.name && it.fields.size < path.fields.size && it.fields.indices.all { i -> it.fields[i].name == path.fields[i].name } }
}

/** Prepares the use of the value of [exp] as a shared object when the function may own it. [operands] are as for [forgetYieldedOwned]. */
internal fun LinearizationContext.shareYieldedOwned(exp: ExpEmbedding, operands: List<ExpEmbedding> = listOf(exp)) {
    establishLaws(exp)
    forgetYieldedOwned(listOf(exp), operands)
}

/**
 * Makes unknown what the shared state says about each object that the function owns and the value of one of [exps] may
 * be, or from which a `@Pure` call may read that value. The caller stores the elements of the arrays in [stored] there next.
 * [operands] are the expressions evaluated so far together with [exps], and include them. Where one may assign a variable or
 * an owned property that [exps] read, no path denotes the value it had, and the whole shared state is forgotten. Where one
 * moves an object out of such a variable, the variable still denotes it.
 */
internal fun LinearizationContext.forgetYieldedOwned(
    exps: List<ExpEmbedding>, operands: List<ExpEmbedding>, stored: List<OwnedPath> = emptyList(),
) {
    val state = foldState ?: return
    if (!holdsSharedState || forgetReassigned(exps, operands)) return
    val owned = exps.flatMap { exp -> exp.denotedPaths(state) { true }.filter { state.mayOwn(it) || state.isMoved(it.root) } }.distinct()
        .filterNot(state::sharesNothing)
    if (owned.isNotEmpty()) markSharedOwned()
    state.forgetShared(this, owned.filterNot { it in stored && state.holdsArray(it) })
}

/** Assumes that the object that the variable [exp] denotes now is new, if the function owns it. */
internal fun LinearizationContext.assumeOwnedNew(exp: ExpEmbedding) {
    val path = exp.ownedPath()?.takeIf { it.fields.isEmpty() } ?: return
    if (foldState?.holds(path) == true) assumeNew(path.root.toViperExp(this))
}

/** Whether the value of [exp] may be an object that the function owns or has owned, in a program that reads shared properties. */
internal fun LinearizationContext.mayYieldOwned(exp: ExpEmbedding): Boolean {
    val state = foldState ?: return false
    return holdsSharedState && exp.denotedPaths(state) { true }.any { state.mayOwn(it) || state.hasHeld(it.root) }
}

/**
 * Whether [call] keeps the shared state by the `changes` clause of its target and takes an object that the function owns, whose
 * `@Unique` properties the callee may assign.
 */
private fun LinearizationContext.mayReplaceProperty(call: Invocation): Boolean = when (val target = call.target) {
    is InvocationTarget.Method -> typeResolver.changes[target.callable.name] != null && call.operands.any { mayYieldOwned(it.value) }
    InvocationTarget.FunctionValue, is InvocationTarget.Unmodelled, is InvocationTarget.Write, is InvocationTarget.BuilderWrite, is InvocationTarget.ArrayBulkWrite -> false
}

/** Whether [exp] itself may replace the value of a `@Unique` property of an object that the function owns and keep the shared state. */
private fun LinearizationContext.mayAssignOwnedProperty(exp: ExpEmbedding): Boolean = when (exp) {
    is Invocation -> exp.propertyWrite()?.field?.isUnique ?: mayReplaceProperty(exp)
    is ObjectEquality -> exp.executed.subtree().any { mayAssignOwnedProperty(it) }
    is FunctionCall, is RepresentationObserverCall, is InlineCall, is PureCallbackApplication,
    is LemmaCall, is OpaqueExpression -> false
    is Assign, is BindOwnedField -> false
    is ForgetNode, is PlainNode -> false
}

private fun Invocation.mayAssignProperty(): Boolean = when (target) {
    InvocationTarget.FunctionValue, is InvocationTarget.Method, is InvocationTarget.Unmodelled,
    is InvocationTarget.Write -> true
    is InvocationTarget.BuilderWrite, is InvocationTarget.ArrayBulkWrite -> false
}

/** Whether evaluating one of [operands] may assign the root or a property of [path]. */
internal fun mayReassign(path: OwnedPath, operands: List<ExpEmbedding>): Boolean = operands.any { operand ->
    operand.subtree().any {
        it.assignedVariable()?.name == path.root.name || path.fields.isNotEmpty() && it is Invocation && it.mayAssignProperty()
    }
}

/**
 * Forgets the shared state when one of [operands] may assign a part of a path that has held an object the function owns and
 * that the value of one of [exps] may come from. Returns whether it did.
 */
internal fun LinearizationContext.forgetReassigned(exps: List<ExpEmbedding>, operands: List<ExpEmbedding>): Boolean {
    val state = foldState ?: return false
    val evaluated = operands.flatMap { it.subtree() }
    val assigned = evaluated.mapNotNull { it.assignedVariable()?.name }.toSet()
    val assignsProperty = evaluated.any { mayAssignOwnedProperty(it) }
    if (assigned.isEmpty() && !assignsProperty) return false
    val reassigned = exps.any { exp ->
        exp.denotedPaths(state) { true }.any {
            (it.root.name in assigned || assignsProperty && it.fields.isNotEmpty()) && state.hasHeld(it.root)
        }
    }
    if (reassigned) forgetForOwned()
    return reassigned
}
