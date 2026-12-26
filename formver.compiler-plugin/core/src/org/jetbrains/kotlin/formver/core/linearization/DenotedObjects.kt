package org.jetbrains.kotlin.formver.core.linearization

import org.jetbrains.kotlin.formver.core.conversion.sharesConstructed
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.formver.common.FoldOwnershipCondition
import org.jetbrains.kotlin.formver.common.FoldOwnershipRule
import org.jetbrains.kotlin.formver.core.conversion.constructedOpen
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.injectionOrNull

/**
 * The tracked path of an owned [receiver], or `null` when the access havocs or drops.
 *
 * An owned receiver the fold state cannot name, one that is not a variable followed by `@Unique` properties, is read
 * with a havoc: the value read is unconstrained, so this is sound. A write through it would leave the value its
 * predicate holds stale, so it is an error. So is a write through a [receiver] that is not owned as a whole but may
 * denote an object the function owns, such as a conditional with an owned arm. For a write, [written] is what [receiver] may denote.
 */
internal fun LinearizationContext.ownedReceiverPath(
    receiver: ExpEmbedding,
    receiverOwned: Boolean,
    written: List<DenotedObject>? = null,
): OwnedPath? {
    val isWrite = written != null
    if (foldState != null && with(typeResolver) { (receiver.type.pretype as? ClassTypeEmbedding)?.isManual } != false) return null
    if (!receiverOwned) {
        val mayWriteOwned = written != null && receiver.ownedPath() == null &&
            foldState?.let { state -> written.any { state.mayOwn(it.path) } } == true
        if (mayWriteOwned) {
            throw FoldStateException(source,
                FoldOwnershipCondition(FoldOwnershipRule.UNTRACKED_WRITE_RECEIVER, writeSite = source))
        }
        return null
    }
    if (!isWrite && equalityEvaluation != EqualityEvaluation.EXECUTED) return receiver.pureReadPath()
    if (foldState == null) return null
    val path = receiver.ownedPath()
    if (path == null && isWrite) {
        throw FoldStateException(source,
            FoldOwnershipCondition(FoldOwnershipRule.UNTRACKED_WRITE_RECEIVER, writeSite = source))
    }
    return path
}

/** The tracked path of the receiver [operand] of a write, as [ownedReceiverPath] finds it. */
internal fun LinearizationContext.writtenReceiverPath(operand: InvocationOperand, receiverOwned: Boolean): OwnedPath? =
    ownedReceiverPath(operand.value, receiverOwned, written = objectsOf(operand))

/** The objects that [operand], evaluated just now, may be. */
internal fun LinearizationContext.objectsOf(operand: InvocationOperand): List<DenotedObject> = objectsOf(operand.value, operand.denotes)

/**
 * The objects that [value], evaluated just now, may be. The uniqueness checker says which paths of the program it [denotes]. Only
 * the encoding knows its own variables: a [value] that reads one is the object there, and the new objects that [value] may be are
 * in temporaries. Where the checker gives no answer, [denotes] is `null` and the answer is that of [denotedObjects].
 */
internal fun LinearizationContext.objectsOf(value: ExpEmbedding, denotes: List<OwnedPath>?): List<DenotedObject> {
    val state = foldState ?: return emptyList()
    if (denotes == null) return denotedObjects(value)
    if (value.type.injectionOrNull != null) return emptyList()
    val read = value.ownedPath()
    if (read != null && read.root !is FirVariableEmbedding) return objectsAt(listOf(read))
    return objectsAt(denotes) + value.newObjects(state).map { DenotedObject(it, state.point()) }
}

/** The objects at [paths] now, with those that a temporary at the root of one captures. */
private fun LinearizationContext.objectsAt(paths: List<OwnedPath>): List<DenotedObject> =
    foldState?.let { state -> paths.flatMap { state.capturedAt(it) + DenotedObject(it, state.point()) } }.orEmpty()

/** The objects that the value of [exp], evaluated just now, may be. */
internal fun LinearizationContext.denotedObjects(exp: ExpEmbedding): List<DenotedObject> =
    foldState?.let { state -> exp.denotedObjects(state).toList() }.orEmpty()

/** Whether [this] is a constructor call that gives its caller the only path to the new object. */
internal fun ExpEmbedding.isNewObject(): Boolean = newObjectClass() != null

/** The class of the object that [this] constructs, if it is a constructor call that gives its caller the only path to it. */
internal fun ExpEmbedding.newObjectClass(): ClassTypeEmbedding? = when (val exp = ignoringCastsAndMetaNodes()) {
    is Invocation -> when (val target = exp.target) {
        is InvocationTarget.Method -> target.callable.constructedOpen?.takeUnless { isShared() || target.callable.sharesConstructed }
        InvocationTarget.FunctionValue, is InvocationTarget.Unmodelled, is InvocationTarget.Write, is InvocationTarget.BuilderWrite, is InvocationTarget.ArrayBulkWrite -> null
    }
    is FunctionCall, is RepresentationObserverCall, is InlineCall, is PureCallbackApplication,
    is LemmaCall, is OpaqueExpression, is ObjectEquality -> null
    is WriteNode, is ForgetNode, is PlainNode -> null
}

/**
 * Records what the temporary [variable] captures of [operand], which [denotes] its objects. A vararg array captures only its own object, since it stores its
 * elements as shared objects.
 */
internal fun LinearizationContext.capture(variable: VariableEmbedding, operand: ExpEmbedding, denotes: List<OwnedPath>?) {
    val state = foldState ?: return
    val vararg = operand.varargArray()
    state.captureVarargElements(variable, retainedVarargElements(operand))
    val objects = if (vararg != null) listOf(DenotedObject(OwnedPath(vararg.result), state.point())) else objectsOf(operand, denotes)
    if (objects.isNotEmpty()) state.capture(variable, objects)
}

private fun ExpEmbedding.varargArray(): VarargArray? =
    (ignoringCastsAndMetaNodes() as? Block)?.exps?.firstOrNull() as? VarargArray

/** The element objects a vararg operand keeps, even if its callee does not keep the array itself. */
internal fun LinearizationContext.retainedVarargElements(operand: ExpEmbedding): List<DenotedObject> {
    val array = operand.varargArray()?.result ?: operand.ignoringCastsAndMetaNodes() as? VariableEmbedding ?: return emptyList()
    return foldState?.capturedVarargElements(array).orEmpty()
}

/** The temporaries of the encoding that hold the new objects which the value of this expression may be. No path of the program names them. */
private fun ExpEmbedding.newObjects(state: FoldState): Sequence<OwnedPath> = denotedPaths(state).filter { it.root !is FirVariableEmbedding }

/** The paths of the [denotedObjects] of this expression. */
internal fun ExpEmbedding.denotedPaths(
    state: FoldState,
    passesThrough: (VariableEmbedding) -> Boolean = { !it.isBorrowed },
): Sequence<OwnedPath> = denotedObjects(state, passesThrough).map { it.path }

/**
 * The objects on tracked paths that the value of this expression may be, or that it may be below: the one at its own path, or those
 * inside a conditional, a block, a cast, a `@Pure` call or the operand that a temporary captures. [passesThrough] says
 * whether such a call may return what a parameter takes, which by default a `@Borrowed` one rules out.
 */
private fun ExpEmbedding.denotedObjects(
    state: FoldState,
    passesThrough: (VariableEmbedding) -> Boolean = { !it.isBorrowed },
): Sequence<DenotedObject> {
    if (type.injectionOrNull != null) return emptySequence()
    ownedPath()?.let { return state.capturedAt(it).asSequence() + DenotedObject(it, state.point()) }
    return when (val value = ignoringCastsAndMetaNodes()) {
        is LiteralEmbedding, is LambdaExp, is InlineCall, is InhaleDirect -> emptySequence()
        is Invocation -> when (value.target) {
            is InvocationTarget.Write, is InvocationTarget.BuilderWrite, is InvocationTarget.ArrayBulkWrite ->
                value.children().flatMap { it.denotedObjects(state, passesThrough) }
            InvocationTarget.FunctionValue, is InvocationTarget.Method, is InvocationTarget.Unmodelled -> emptySequence()
        }
        is Declare -> value.initializer?.takeIf { value.targetOwned != true }?.denotedObjects(state, passesThrough).orEmpty()
        is FieldAccess -> if (value.field.isUnique) value.receiver.denotedObjects(state, passesThrough) else emptySequence()
        is PrimitiveFieldAccess -> if (value.field.isUnique) value.inner.denotedObjects(state, passesThrough) else emptySequence()
        is FunctionCall -> if (value.function.callee is FirPropertySymbol) emptySequence()
            else value.args.zip(value.function.formalArgs).asSequence().filter { (_, formal) -> passesThrough(formal) }
                .flatMap { (arg, _) -> arg.denotedObjects(state, passesThrough) }
        is RepresentationObserverCall, is PureCallbackApplication, is LemmaCall, is OpaqueExpression, is ObjectEquality,
        is WriteNode, is ForgetNode, is PlainNode -> value.children().flatMap { it.denotedObjects(state, passesThrough) }
    }
}
