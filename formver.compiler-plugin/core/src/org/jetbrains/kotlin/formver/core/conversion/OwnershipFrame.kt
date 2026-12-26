/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirSmartCastExpression
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.formver.core.embeddings.expression.BindingMode
import org.jetbrains.kotlin.formver.core.embeddings.expression.FirVariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.RootBinding
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.core.linearization.OwnedShape
import org.jetbrains.kotlin.formver.uniqueness.plugin.FunctionUniquenessAnalysis
import org.jetbrains.kotlin.formver.uniqueness.plugin.Path
import org.jetbrains.kotlin.formver.uniqueness.plugin.Uniqueness
import org.jetbrains.kotlin.formver.uniqueness.plugin.UniquenessState
import org.jetbrains.kotlin.formver.uniqueness.plugin.hasInferredUniqueness
import org.jetbrains.kotlin.formver.uniqueness.plugin.resolveAccessState

/** What the objects that an expression may denote are to the function. */
enum class Ownership {
    /** The expression denotes the object of one path, which is owned, and no other object. */
    Owned,

    /** The expression may denote an object of an owned path, but not that one object for certain. */
    OneOf,

    /** No path the expression may denote is owned. */
    NotOwned,
}

/**
 * The uniqueness facts for one body being converted: a function or construction initializer, or a body inlined at a call, which is an
 * inline function's body, a lambda invoked in place, or a default argument.
 *
 * Paths in the body are rooted at the symbols of the function the body belongs to, and [analysis] answers for them.
 * An inlined body's parameters are bound to the variables that stand for them at the call by [bindings]. [parent] is
 * the frame of the body containing the call, which is the body that runs the inlined one: for a lambda, the body that
 * invokes it, not the one it is written in. [analysis] is `null` when there are no facts, and then nothing is owned.
 *
 * [receivers] are the dispatch and extension receivers of a function's own body, each with the symbol [analysis] roots
 * its paths at.
 */
class OwnershipFrame private constructor(
    val analysis: FunctionUniquenessAnalysis?,
    private val parent: OwnershipFrame?,
    private val stateInParent: (FunctionUniquenessAnalysis) -> UniquenessState,
    val bindings: List<RootBinding>,
    private val outerScope: List<VariableEmbedding>,
    private val receivers: List<Pair<VariableEmbedding, FirBasedSymbol<*>>>,
    private val storage: VariableEmbedding? = null,
    private val storageShape: ((FunctionUniquenessAnalysis, UniquenessState) -> OwnedShape)? = null,
    /** Roots of the body that hold no ownership whatever [analysis] finds: the captures of a lambda value. */
    private val sharedRoots: Set<FirBasedSymbol<*>> = emptySet(),
    /** The primary constructor whose entry state this frame describes, for its preconditions. */
    private val enteredConstructor: FirConstructorSymbol? = null,
    /** Whether the signature of a body that runs this one, through one inlined call or several, carries `@Unique` or `@Borrowed`. */
    val runUnderOwningSignature: Boolean = false,
) {
    /**
     * A frame for a body inlined at [callSite], which runs while the call holds its arguments. [outerScope] are the
     * variables in scope at the call. The body holds no ownership below [sharedRoots]. [callerSignatureOwns] says whether the
     * signature of the body containing the call, or of one that runs that body, carries `@Unique` or `@Borrowed`.
     */
    fun inlined(
        analysis: FunctionUniquenessAnalysis?,
        callSite: FirElement,
        bindings: List<RootBinding>,
        outerScope: List<VariableEmbedding>,
        callerSignatureOwns: Boolean,
        sharedRoots: Set<FirBasedSymbol<*>> = emptySet(),
    ) = OwnershipFrame(
        analysis, this, { it.stateInsideCall(callSite) }, bindings, outerScope, emptyList(), sharedRoots = sharedRoots,
        runUnderOwningSignature = callerSignatureOwns,
    )

    /**
     * A frame for a default argument of the function called at [callSite], evaluated before the call takes anything.
     * [callerSignatureOwns] is as for [inlined].
     */
    fun forDefault(
        analysis: FunctionUniquenessAnalysis?, callSite: FirElement, outerScope: List<VariableEmbedding>, callerSignatureOwns: Boolean,
    ) = OwnershipFrame(
        analysis, this, { it.stateBefore(callSite) }, emptyList(), outerScope, emptyList(), runUnderOwningSignature = callerSignatureOwns,
    )

    /**
     * The variables in scope at the calls that run this body, besides [ownScope], the variables of the body itself,
     * and the function's own receivers.
     */
    fun scopeWith(ownScope: List<VariableEmbedding>): List<VariableEmbedding> =
        (ownScope + outerScope + receivers.map { it.first } + listOfNotNull(storage)).distinctBy { it.name }

    /** The path [expression] denotes, or `null` when it denotes none, more than one, or a shared capture. */
    fun pathOf(expression: FirExpression): Path? =
        pathsOf(expression).singleOrNull()?.takeUnless { it.firstOrNull() in sharedRoots }

    private fun pathsOf(expression: FirExpression): List<Path> {
        val paths = analysis?.pathsOf(expression) ?: return emptyList()
        val parameter = enteredConstructor?.let { expression.rootParameter(it) } ?: return paths
        return paths.map { path -> listOf(parameter) + path.dropWhile { it is FirClassSymbol<*> }.drop(1) }
    }

    /**
     * The ownership on entry to [element] of what [expression] denotes, where a path is owned as [ownsBefore] says. Apart
     * from the object under construction, a
     * path rooted at a non-local property is a field of a shared `this`, of a call result or a top-level property,
     * which no receiver the function owns holds, so it is not owned.
     */
    fun ownershipBefore(element: FirElement, expression: FirExpression): Ownership {
        val paths = pathsOf(expression)
        val owned = paths.any { path ->
            val root = path.first()
            (root !is FirPropertySymbol || root.isLocal) && ownsBefore(element, path)
        }
        return when {
            !owned -> Ownership.NotOwned
            paths.size == 1 && analysis?.producesOnlyPaths(expression) == true -> Ownership.Owned
            else -> Ownership.OneOf
        }
    }

    private fun FirExpression.rootParameter(constructor: FirConstructorSymbol): FirValueParameterSymbol? = when (this) {
        is FirSmartCastExpression -> originalExpression.rootParameter(constructor)
        is FirPropertyAccessExpression -> constructor.parameterReadBy(this) ?: dispatchReceiver?.rootParameter(constructor)
        else -> null
    }

    /** Whether [expression] can denote a path rooted in a shared capture of a detached lambda. */
    context(context: CheckerContext)
    fun readsSharedCapture(expression: FirExpression): Boolean =
        (sharedRoots.isNotEmpty() && expression.resolveAccessState().children.keys.any { it in sharedRoots }) ||
            parent?.readsSharedCapture(expression) == true

    /** Whether this frame preserves analyzed ownership for [expression]'s receiver paths. */
    context(context: CheckerContext)
    fun canUseReceiverFacts(expression: FirExpression): Boolean {
        if (readsSharedCapture(expression)) return false
        val roots = expression.resolveAccessState().children.keys
        return roots.none { root -> activeBindings.firstOrNull { it.root == root }?.mode == BindingMode.Released }
    }

    /**
     * Whether the body owns [path] on entry to [element]. A path rooted at a local of inferred uniqueness is owned when
     * the flow analysis finds it `Unique` there. Any other path is owned when every part of it is declared `@Unique`,
     * at every point: the root of a borrowed parameter whose argument the caller owns counts as declared `@Unique`.
     * The linearizer rejects an access to a path that is owned by declaration and was moved before the access.
     */
    fun ownsBefore(element: FirElement, path: Path): Boolean = owns(path) { it.stateBefore(element) }

    /** Whether the body owns [path] on exit from [element], as [ownsBefore] decides it on entry. */
    fun ownsAfter(element: FirElement, path: Path): Boolean = owns(path) { it.stateAfter(element) }

    private fun owns(path: Path, state: (FunctionUniquenessAnalysis) -> UniquenessState): Boolean {
        val root = path.firstOrNull()
        val facts = analysis
        if (facts == null || root in sharedRoots) return false
        if (enteredConstructor == null && root?.hasInferredUniqueness == true) return facts.owns(state(facts), path)
        val below = if (ownedView(path)) path.drop(1) else path
        return below.all { facts.declaredUniqueness(it) == Uniqueness.Unique }
    }

    /** This frame and the frames that run it, the innermost first. */
    private val running: Sequence<OwnershipFrame>
        get() = generateSequence(this) { it.parent }

    /**
     * Each of the [running] frames with its state at the point that [point] gives in this frame's body, which in a frame
     * that runs another is inside the call that runs it. The state is `null` where the frame has no facts.
     */
    private fun statesAt(point: (FunctionUniquenessAnalysis) -> UniquenessState): List<Pair<OwnershipFrame, UniquenessState?>> =
        generateSequence(this to analysis?.let(point)) { (frame, _) ->
            frame.parent?.let { parent -> parent to parent.analysis?.let(frame.stateInParent) }
        }.toList()

    /** The symbol that the analyses root the paths of [variable] at, when no frame binds it. */
    private fun rootOf(variable: VariableEmbedding): FirBasedSymbol<*>? = (variable as? FirVariableEmbedding)?.symbol
        ?: running.last().receivers.firstOrNull { it.first.name == variable.name }?.second

    /** The bindings of this frame and of the frames that run it: those of the inlined calls in progress. */
    val activeBindings: Sequence<RootBinding>
        get() = running.flatMap { it.bindings }

    /** Whether some root is `Unique` somewhere in the body's function. */
    val ownsAnyPath: Boolean
        get() = analysis?.ownsAnyPath == true

    /**
     * The roots with a path below them that is not `Shared` somewhere in this body's function or in the function of a
     * body that runs this one.
     */
    val ownedRootsOfRunningBodies: Set<FirBasedSymbol<*>>
        get() = running.flatMapTo(mutableSetOf()) { it.analysis?.ownedRoots.orEmpty() }

    /** Whether [path] is rooted at a borrowed parameter whose argument the caller owns, which the body owns too. */
    private fun ownedView(path: Path): Boolean {
        return activeBindings.firstOrNull { it.root == path.first() }?.isOwnedView == true
    }

    private val RootBinding.isOwnedView: Boolean
        get() = mode == BindingMode.Borrowed && !formal.isUnique

    /**
     * The paths below [variable] that hold nothing at the point [point] gives in this frame's body, when [variable]
     * is owned there, and `null` when it is not.
     *
     * The frame that answers for [variable] is the innermost one that binds it, and otherwise the innermost one whose
     * state at the point has it as a root. In an ancestor frame the point is inside the call that runs the next frame.
     */
    fun movedBelowOwned(variable: VariableEmbedding, point: (FunctionUniquenessAnalysis) -> UniquenessState): List<Path>? {
        val chain = statesAt(point)
        for ((frame, state) in chain) {
            val binding = frame.bindings.firstOrNull { it.variable.name == variable.name } ?: continue
            val root = binding.root ?: return null
            val analysis = frame.analysis ?: return null
            if (state == null || binding.mode == BindingMode.Released) return null
            return if (analysis.owns(state, listOf(root), binding.isOwnedView)) analysis.movedBelow(state, root) else null
        }
        val symbol = rootOf(variable) ?: return null
        for ((frame, state) in chain) {
            val analysis = frame.analysis ?: continue
            if (state == null || !analysis.hasRoot(state, symbol)) continue
            return if (analysis.owns(state, listOf(symbol))) analysis.movedBelow(state, symbol) else null
        }
        return null
    }

    /**
     * Whether [variable] is declared to own its object in the frame that answers for it, as [movedBelowOwned] chooses it:
     * a binding that is not released, or a root declared `@Unique`. `null` for a local of inferred uniqueness, whose
     * ownership depends on the program point.
     */
    fun declaresOwned(variable: VariableEmbedding): Boolean? {
        running.firstNotNullOfOrNull { frame -> frame.bindings.firstOrNull { it.variable.name == variable.name }?.let { frame to it } }
            ?.let { (frame, binding) -> return binding.root != null && frame.analysis != null && binding.mode != BindingMode.Released }
        val symbol = rootOf(variable) ?: return false
        if (symbol.hasInferredUniqueness) return null
        return running.firstNotNullOfOrNull { it.analysis }?.declaredUniqueness(symbol) == Uniqueness.Unique
    }

    fun storageShapes(point: (FunctionUniquenessAnalysis) -> UniquenessState): List<OwnedShape> =
        statesAt(point).mapNotNull { (frame, state) ->
            val facts = frame.analysis
            if (facts != null && state != null) frame.storageShape?.invoke(facts, state) else null
        }

    companion object {
        /** The frame of a function's own body, whose [receivers] are paired with the symbols they are rooted at. */
        fun root(analysis: FunctionUniquenessAnalysis?, receivers: List<Pair<VariableEmbedding, FirBasedSymbol<*>>>) =
            OwnershipFrame(analysis, null, { error("A function's own body has no caller.") }, emptyList(), emptyList(), receivers)

        /** The frame of a specification that [holder] states. That of a primary constructor sees the ownership at its entry. */
        fun specification(
            holder: FirFunctionSymbol<*>, analysis: FunctionUniquenessAnalysis?, receivers: List<Pair<VariableEmbedding, FirBasedSymbol<*>>>,
        ) = OwnershipFrame(analysis, null, { error("A specification has no caller.") }, emptyList(), emptyList(), receivers,
            enteredConstructor = (holder as? FirConstructorSymbol)?.takeIf { it.isPrimary })

        /** The frame of a lambda value's own body, where the [captured] roots are shared. */
        fun lambdaValue(analysis: FunctionUniquenessAnalysis?, captured: Set<FirBasedSymbol<*>>) =
            OwnershipFrame(analysis, null, { error("A function's own body has no caller.") }, emptyList(), emptyList(),
                emptyList(), sharedRoots = captured)

        fun withStorage(
            analysis: FunctionUniquenessAnalysis?,
            storage: VariableEmbedding,
            shape: (FunctionUniquenessAnalysis, UniquenessState) -> OwnedShape,
        ) = OwnershipFrame(analysis, null, { error("A function's own body has no caller.") }, emptyList(), emptyList(),
            emptyList(), storage, shape)
    }
}
