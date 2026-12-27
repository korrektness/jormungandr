/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.PersistentSet
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentMapOf
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirSafeCallExpression
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.types.isNothingOrNullableNothing
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.unwrapSubstitutionOverrides
import org.jetbrains.kotlin.formver.intrinsics.plugin.aliasedArrayCopyDestination
import org.jetbrains.kotlin.formver.intrinsics.plugin.aliasedStringBuilderReceiver
import org.jetbrains.kotlin.formver.facts.receiverTemporaryInitializer
import org.jetbrains.kotlin.formver.facts.collectTails
import org.jetbrains.kotlin.formver.facts.removeCast
import org.jetbrains.kotlin.formver.facts.unwrapResolvedExpression

/** The selection made before a receiver-gated access takes any operands. */
data class ModelAccessFact(val checked: Boolean, val result: Uniqueness) {
    fun join(other: ModelAccessFact): ModelAccessFact =
        ModelAccessFact(checked && other.checked, result.join(other.result))
}

/** The pre-move facts used to restore borrowed operands and publish the result on call completion. */
data class CallEntryFact(val paths: UniquenessState, val model: ModelAccessFact?, val loans: List<FirExpression>) {
    /** For the same call, only the choice of checked or unchecked model can change which operands are lent. */
    fun join(other: CallEntryFact): CallEntryFact {
        val joined = if (model == null || other.model == null) null else model.join(other.model)
        val joinedLoans = if (joined?.checked == model?.checked) loans else other.loans
        return CallEntryFact(paths.join(other.paths), joined, joinedLoans)
    }
}

/**
 * The paths, pending calls, and completed receiver-gated accesses on the routes to a CFG point. Where a producer
 * occurs on only one arm of a join, its fact describes the routes on which that producer supplies a value.
 */
data class UniquenessFlowFacts(
    val paths: UniquenessState,
    val accesses: PersistentMap<FirQualifiedAccessExpression, ModelAccessFact> = persistentMapOf(),
    val callEntries: PersistentMap<FirFunctionCall, CallEntryFact> = persistentMapOf(),
    /** The `var`s that a closure created on some path to here captures; a store into one is shared. */
    val capturedSlots: PersistentSet<FirBasedSymbol<*>> = persistentSetOf(),
) {
    fun join(other: UniquenessFlowFacts): UniquenessFlowFacts = UniquenessFlowFacts(
        paths.join(other.paths),
        if (accesses == other.accesses) accesses else accesses.builder().apply {
            for ((site, fact) in other.accesses) put(site, get(site)?.join(fact) ?: fact)
        }.build(),
        if (callEntries == other.callEntries) callEntries else callEntries.builder().apply {
            for ((site, fact) in other.callEntries) put(site, get(site)?.join(fact) ?: fact)
        }.build(),
        capturedSlots.addAll(other.capturedSlots),
    )

    context(context: CheckerContext)
    fun classify(access: FirQualifiedAccessExpression): ModelAccessFact? {
        val callee = access.toResolvedCallableSymbol() ?: return null
        val receiver = access.receiverRequiringModelOwnership(callee) ?: return null
        val checked = ownsReceiver(receiver)
        val result = if (checked) access.resolveTerminalUniqueness() else access.uncheckedModelResultUniqueness(callee)
        return ModelAccessFact(checked, result)
    }

    context(context: CheckerContext)
    fun ownsReceiver(receiver: FirExpression): Boolean {
        val denoted = receiver.unwrapResolvedExpression().removeCast()
        val symbol = (denoted as? FirPropertyAccessExpression)?.calleeReference?.symbol
        if (symbol?.borrowedViewSource() != null) return false
        val paths = denoted.resolveAccessState().enumeratePaths().take(2).toList()
        val root = paths.singleOrNull()?.first()
        if (paths.size > 1) return false
        if (root is FirPropertySymbol && !root.isLocal && !denoted.isOwnedConstructionRootOnEveryPath(root)) return false
        return uniquenessOf(denoted) == Uniqueness.Unique
    }

    context(context: CheckerContext)
    fun uniquenessOf(expression: FirExpression): Uniqueness {
        return resultProducers(expression).fold(Uniqueness.Unique) { result, terminal ->
            result.join(terminalUniqueness(terminal))
        }
    }

    context(context: CheckerContext)
    fun hasSharedModelResult(expression: FirExpression): Boolean = resultProducers(expression).any { terminal ->
        terminal is FirQualifiedAccessExpression && terminal.hasReceiverGate() && accesses[terminal]?.result != Uniqueness.Unique
    }

    /** Whether [expression] is declared below an owner that is not owned here: an inferred local, or the result of an unchecked model. */
    context(context: CheckerContext)
    fun hasLostOwner(expression: FirExpression): Boolean = expression.resolveAccessState().children.keys.any { root ->
        val fact = paths.children[root]?.data
        (fact == Uniqueness.Shared || fact == Uniqueness.Unknown) &&
            root.hasInferredUniqueness && root.resolveDeclaredUniqueness() == Uniqueness.Unique
    } || hasSharedModelResult(expression)

    context(context: CheckerContext)
    private fun terminalUniqueness(terminal: FirExpression): Uniqueness {
        if (terminal is FirQualifiedAccessExpression) {
            accesses[terminal]?.let { return it.result }
            if (terminal.hasReceiverGate()) return Uniqueness.Shared
        }
        val declared = terminal.resolveTerminalUniqueness()
        return terminal.resolveAccessState().enumeratePaths().fold(declared) { result, path ->
            val root = path.first()
            val pathFact = if (root.hasInferredUniqueness && root !in paths.children) Uniqueness.Shared else paths.uniquenessAlong(path)
            result.join(pathFact)
        }
    }
}

/**
 * Whether the receiver [this] is owned by declaration: it denotes at most one path, which is not a field of a shared
 * object, and every value it may produce is declared `@Unique`. A path is `@Unique` when each of its parts is declared
 * so, and the result of a receiver-gated access is `@Unique` as its model declares when the receiver of that access
 * is owned by declaration in turn. [inferred] gives the uniqueness of a path rooted at a local of inferred uniqueness.
 */
context(context: CheckerContext)
internal fun FirExpression.isOwnedReceiverByDeclaration(inferred: (Path) -> Uniqueness): Boolean {
    val denoted = unwrapResolvedExpression().removeCast()
    val symbol = (denoted as? FirPropertyAccessExpression)?.calleeReference?.symbol
    if (symbol?.borrowedViewSource() != null) return false
    val paths = denoted.resolveAccessState().enumeratePaths().take(2).toList()
    if (paths.size > 1) return false
    val root = paths.singleOrNull()?.first()
    if (root is FirPropertySymbol && !root.isLocal && !denoted.isOwnedConstructionRootOnEveryPath(root)) return false
    return resultProducers(denoted).all { it.declaredTerminalUniqueness(inferred) == Uniqueness.Unique }
}

context(context: CheckerContext)
private fun FirExpression.declaredTerminalUniqueness(inferred: (Path) -> Uniqueness): Uniqueness {
    val callee = (this as? FirQualifiedAccessExpression)?.toResolvedCallableSymbol()
    val gate = callee?.let { receiverRequiringModelOwnership(it) }
    if (gate != null) {
        return if (gate.isOwnedReceiverByDeclaration(inferred)) resolveTerminalUniqueness() else uncheckedModelResultUniqueness(callee)
    }
    return resolveAccessState().enumeratePaths().fold(resolveTerminalUniqueness()) { result, path ->
        result.join(if (path.first().hasInferredUniqueness) inferred(path) else path.resolveDeclaredUniqueness())
    }
}

context(context: CheckerContext)
private fun FirExpression.isOwnedConstructionRootOnEveryPath(root: FirPropertySymbol): Boolean {
    val origins = constructionRootOwnership(root).toList()
    return origins.isNotEmpty() && origins.all { it }
}

context(context: CheckerContext)
internal fun FirExpression.isOnlyUnownedPropertyRoot(root: FirBasedSymbol<*>): Boolean =
    root is FirPropertySymbol && !root.isLocal && constructionRootOwnership(root).none { it }

context(context: CheckerContext)
private fun FirExpression.constructionRootOwnership(root: FirPropertySymbol): Sequence<Boolean> =
    resultProducers(this).filter { root in it.resolveAccessState().children }.flatMap { terminal ->
        val access = terminal as? FirPropertyAccessExpression
        val receiver = access?.pathReceiver
        if (receiver != null && root in receiver.resolveAccessState().children) {
            receiver.constructionRootOwnership(root)
        } else {
            sequenceOf(access != null && (access.calleeReference.symbol as? FirPropertySymbol)?.unwrapSubstitutionOverrides() == root && access.isOwnedConstructionField())
        }
    }

context(context: CheckerContext)
private fun FirQualifiedAccessExpression.hasReceiverGate(): Boolean =
    toResolvedCallableSymbol()?.let { receiverRequiringModelOwnership(it) } != null

context(context: CheckerContext)
internal fun FirExpression.producesOnlyPaths(): Boolean = resultProducers(this).all {
    it.resolvedType.isNothingOrNullableNothing || it.resolveAccessState().enumeratePaths().any()
}

context(context: CheckerContext)
private fun resultProducers(expression: FirExpression): Sequence<FirExpression> {
    val terminal = expression.unwrapResolvedExpression().removeCast()
    val tails = terminal.collectTails().toList()
    if (tails.isNotEmpty()) return tails.asSequence().flatMap { resultProducers(it) }
    val source = when (terminal) {
        is FirPropertyAccessExpression -> terminal.calleeReference.symbol?.receiverTemporaryInitializer
        is FirSafeCallExpression -> terminal.selector as? FirExpression
        else -> terminal.aliasedArrayCopyDestination(context.session) ?: terminal.aliasedStringBuilderReceiver(context.session)
    }
    return if (source == null) sequenceOf(terminal) else resultProducers(source)
}
