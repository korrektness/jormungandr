package org.jetbrains.kotlin.formver.core.linearization

import org.jetbrains.kotlin.formver.core.conversion.givesUp
import org.jetbrains.kotlin.formver.common.FoldOwnershipCondition
import org.jetbrains.kotlin.formver.common.FoldOwnershipRule
import org.jetbrains.kotlin.formver.core.asPosition
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain
import org.jetbrains.kotlin.formver.core.embeddings.*
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.asInfo
import org.jetbrains.kotlin.formver.core.embeddings.callables.toMethodCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.names.sourceSpelling
import org.jetbrains.kotlin.formver.uniqueness.plugin.OperandMode
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Method
import org.jetbrains.kotlin.formver.viper.ast.Stmt

/**
 * Whether the callee has the argument for [formal] on loan. A callee that only reads an operand borrows it where the parameter
 * is `@Borrowed`, and otherwise the caller lends it nothing.
 */
internal fun isLoan(formal: VariableEmbedding, mode: OperandMode): Boolean =
    mode == OperandMode.Lend || mode == OperandMode.LendOwned || mode == OperandMode.Read && formal.isBorrowed

/** The held [path] that a call passes for [formal] with [mode]. */
internal data class HeldArgument(val path: OwnedPath, val formal: VariableEmbedding, val mode: OperandMode)

/**
 * The arguments that are held paths, but for a parameter left unused. An argument lent as a shared object that is not a path
 * itself stands for every held path it may denote.
 */
internal fun LinearizationContext.heldPaths(
    operands: List<InvocationOperand>,
    formals: List<VariableEmbedding>,
): List<HeldArgument> {
    val state = foldState ?: return emptyList()
    return operands.zip(formals).filterNot { (_, formal) -> formal.isUnused }.flatMap { (operand, formal) ->
        val own = listOfNotNull(operand.value.ownedPath())
        val paths = if (isLoan(formal, operand.mode) && state.lendsShared(formal)) own + objectsOf(operand).map { it.path } else own
        paths.distinct().filter(state::holds).map { HeldArgument(it, formal, operand.mode) }
    }
}

/** Takes back [lent], the held arguments of a call with their parameters, from a callee that with [returnsOwned] returns an owned object. */
internal fun LinearizationContext.takeBack(lent: List<HeldArgument>, returnsOwned: Boolean) {
    val state = foldState ?: return
    state.lend(lent.filter { isLoan(it.formal, it.mode) && !it.formal.isHeldFormal }.map { it.path }, returnsOwned)
    for ((path, formal, mode) in lent) {
        when {
            mode.givesUp -> state.releaseToCallee(this, path, formal)
            !isLoan(formal, mode) -> {}
            // The callee only reads a `@Held` argument.
            formal.isHeldFormal -> {}
            // The callee may write through its shared view of the argument, so the caller's values are stale.
            state.lendsShared(formal) -> {
                state.refresh(this, path)
                state.reclaimElements(this, path)
            }
            else -> state.restoreBorrowed(this, path, state.trackedClass(formal.type))
        }
    }
}

/** Gives the body of an inline call what [binding] holds for it on entry. */
internal fun LinearizationContext.enterBinding(binding: RootBinding, state: FoldState) {
    val path = OwnedPath(binding.variable)
    when (binding.mode) {
        BindingMode.Borrowed, BindingMode.Consumed -> {
            binding.takenPath?.let { takeOperand(it, path) }
            if (!binding.familyUpcast) exposeFor(path, binding.formal)
        }
        BindingMode.Released -> {
            val denoted = objectsOf(binding.argument, binding.denotes)
            val reached = if (binding.denotes == null) binding.argument.denotedPaths(state) { true }.toList() else denoted.map { it.path }
            if (reached.any(state::mayOwn)) markSharedOwned()
            assumeOwnedNew(binding.argument)
            state.release(this, path)
            if (!binding.formal.isBorrowed) {
                state.share(denoted)
                state.capture(binding.variable, emptyList())
            }
        }
    }
}

/** Moves what [source] holds to the temporary [target], which an operand of an inline call stored before the later operands ran. */
private fun LinearizationContext.takeOperand(source: OwnedPath, target: OwnedPath) {
    val state = foldState ?: return
    val denoted = state.capturedAt(target)
    checkStillOwned(denoted)
    denoted.firstOrNull(state::isReplaced)?.let { rejectOperand(FoldOwnershipRule.REPLACED_OPERAND, it) }
    state.capture(target.root, emptyList())
    state.tidy(this, source)
    state.transfer(this, source, target)
}

/**
 * Takes back from the body of an inline call what [binding] held for it, on exit. A borrowed path with fields hands
 * its predicate back from the temporary that held it, which needs the path to be empty still. A `@Borrowed` parameter
 * that holds nothing may have been written to, so every held path its argument may denote gets fresh values.
 */
internal fun LinearizationContext.exitBinding(binding: RootBinding, state: FoldState) {
    val path = OwnedPath(binding.variable)
    when (binding.mode) {
        BindingMode.Consumed -> state.release(this, path)
        BindingMode.Borrowed -> {
            state.close(this, path)
            val retained = binding.retainedPath ?: return
            if (state.holds(retained)) {
                throw FoldStateException(
                    source,
                    FoldOwnershipCondition(FoldOwnershipRule.BORROWED_ASSIGNMENT, retained.toConversionPath()),
                )
            }
            if (binding.familyUpcast) {
                val own = state.trackedClass(retained.fields.lastOrNull()?.type ?: retained.root.type)!!
                val family = state.trackedClass(binding.formal.type)!!
                state.restoreFamily(this, own, family, path)
                state.vacate(this, path)
                state.acquire(this, retained)
            } else state.transfer(this, path, retained)
        }
        BindingMode.Released -> if (binding.formal.isBorrowed) {
            for (lent in objectsOf(binding.argument, binding.denotes).map { it.path }.filter(state::holds).distinct()) {
                if (state.isConstructionRoot(lent)) state.tidy(this, lent) else state.close(this, lent)
                state.refresh(this, lent)
            }
        }
    }
}

/** Transfer fresh concrete arguments into the callee's ownership presentation, recording loans. */
internal fun LinearizationContext.coerceFreshArguments(
    args: List<ExpEmbedding>,
    formals: List<VariableEmbedding>,
    values: List<Exp>,
): List<Triple<Int, ClassTypeEmbedding, ClassTypeEmbedding>> {
    if (foldState == null) return emptyList()
    val loans = mutableListOf<Triple<Int, ClassTypeEmbedding, ClassTypeEmbedding>>()
    args.zip(formals).forEachIndexed { index, (arg, formal) ->
        if (!formal.isUnique || !arg.isFreshUnique()) return@forEachIndexed
        val from = arg.ignoringCastsAndMetaNodes().type.pretype as? ClassTypeEmbedding ?: return@forEachIndexed
        val to = formal.type.pretype as? ClassTypeEmbedding ?: return@forEachIndexed
        if (from == to || !typeResolver.isFamilyView(to)) return@forEachIndexed
        if (!typeResolver.isSubtype(from, to)) throw FoldStateException(source, FoldOwnershipCondition(FoldOwnershipRule.DOWNCAST, typeName = to.name.sourceSpelling))
        val method = typeResolver.familyTransfer(from, to).method
        addFamilyCall(values[index], arg.type.isNullable, method)
        if (formal.isBorrowed) loans += Triple(index, from, to)
    }
    return loans
}

internal fun LinearizationContext.addFamilyCall(value: Exp, nullable: Boolean, method: Method) {
    val call = method.toMethodCall(listOf(value), emptyList(), source.asPosition)
    addStatement {
        if (nullable) Stmt.If(
            Exp.NeCmp(value, RuntimeTypeDomain.nullValue(pos = source.asPosition), source.asPosition),
            Stmt.Seqn(listOf(call)), Stmt.Seqn(), source.asPosition,
        ) else call
    }
}

/** Make the folded predicate that the `@Unique` parameter [formal] takes held for the argument [path]. */
internal fun LinearizationContext.exposeFor(path: OwnedPath, formal: VariableEmbedding) {
    val state = foldState ?: return
    val cls = state.trackedClass(formal.type) ?: return state.close(this, path)
    state.expose(this, path, cls)
}

/**
 * Fold the predicates of [cls] and its superclasses for [obj], which a constructor returned open, the topmost first.
 * Folding takes the predicates of the arguments the constructor stored in `@Unique` properties.
 */
internal fun LinearizationContext.foldConstructed(obj: VariableEmbedding, cls: ClassTypeEmbedding) {
    val exp = obj.toViperExp(this)
    val info = SourceRole.Ownership("`${cls.name.sourceSpelling}`", SourceRole.Ownership.Site.Construction).asInfo
    for (chainClass in generateSequence(cls, typeResolver::superClass).toList().asReversed()) {
        addStatement { Stmt.Fold(hierarchyPredicateAccess(exp, chainClass, source, info), source.asPosition, info) }
    }
}
