/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import kotlinx.collections.immutable.persistentMapOf
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.analysis.cfa.util.previousCfgNodes
import org.jetbrains.kotlin.fir.analysis.cfa.util.traverseToFixedPoint
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.caches.firCachesFactory
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirVariableAssignment
import org.jetbrains.kotlin.fir.extensions.FirExtensionSessionComponent
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.CFGNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.ControlFlowGraph
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.NormalPath
import org.jetbrains.kotlin.fir.resolve.dfa.controlFlowGraph
import org.jetbrains.kotlin.formver.facts.GraphStep
import org.jetbrains.kotlin.formver.facts.initializationGraph
import org.jetbrains.kotlin.formver.locality.plugin.resolveCapturedSymbols
import org.jetbrains.kotlin.formver.readonly.plugin.ReadOnlyContext

/**
 * Session component that caches uniqueness-state flow analysis for control-flow graphs.
 */
internal class GraphUniquenessStatesResolver(session: FirSession) : FirExtensionSessionComponent(session) {
    companion object {
        fun getFactory(): Factory {
            return Factory { session -> GraphUniquenessStatesResolver(session) }
        }
    }

    private val cache = session.firCachesFactory.createCache { graph: ControlFlowGraph, context: CheckerContext ->
        analyzeUniquenessStatesOf(graph, context)
    }

    fun resolveUniquenessStateFlowsOf(
        graph: ControlFlowGraph,
        context: CheckerContext
    ): UniquenessStateFlows =
        cache.getValue(graph, context)

    private fun analyzeUniquenessStatesOf(
        graph: ControlFlowGraph,
        context: CheckerContext
    ): UniquenessStateFlows {
        val maxPathLength = context(context) { graph.longestPathLength() }
        val decisions = mutableMapOf<GraphStep, OperandDecision>()
        val beforeReads = mutableMapOf<CFGNode<*>, PathAwareUniquenessStateFlow>()
        val analyzer = graph.uniquenessStatesAnalyzer(context, maxPathLength) { step, modes -> decisions[step] = modes }
        val outputs = graph.traverseToFixedPoint(
            StepwiseUniquenessAnalyzer(analyzer, graph.implicitReads()) { node, flow -> beforeReads[node] = flow },
        )
        return UniquenessStateFlows(outputs, beforeReads, maxPathLength, decisions)
    }
}

/**
 * The output flows and operand modes at the fixed point, and the path length that joins truncate to. The output of a node that a
 * read without a node runs after (see [GraphStep]) is the flow after that read, and [beforeReads] has the flow before it.
 */
class UniquenessStateFlows internal constructor(
    private val outputs: Map<CFGNode<*>, PathAwareUniquenessStateFlow>,
    private val beforeReads: Map<CFGNode<*>, PathAwareUniquenessStateFlow>,
    private val maxPathLength: Int,
    internal val operandDecisions: Map<GraphStep, OperandDecision>,
) {
    operator fun get(node: CFGNode<*>): PathAwareUniquenessStateFlow? = outputs[node]

    /**
     * Reads the uniqueness state before [node] by joining the output states of its predecessors, truncated as the
     * analysis truncates its joins.
     */
    fun readInputUniquenessStateOf(node: CFGNode<*>): UniquenessState? = readInputFactsOf(node)?.paths

    fun readInputFactsOf(node: CFGNode<*>): UniquenessFlowFacts? {
        val inputs = node.previousCfgNodes.mapNotNull { predecessor -> outputs[predecessor].joinFactsOverEdgeKinds() }
        if (inputs.size <= 1) return inputs.singleOrNull()
        val joined = inputs.reduce(UniquenessFlowFacts::join)
        return joined.copy(paths = joined.paths.truncate(maxPathLength))
    }

    /**
     * Reads the uniqueness state after [node] by joining all path edge kinds.
     */
    fun readOutputUniquenessStateOf(node: CFGNode<*>): UniquenessState =
        outputs[node].joinOverEdgeKinds()

    /** The facts before [step]. */
    internal fun readInputFactsOf(step: GraphStep): UniquenessFlowFacts? =
        if (step.implicitRead == null) readInputFactsOf(step.node) else beforeReads[step.node].joinFactsOverEdgeKinds()

    internal fun readInputUniquenessStateOf(step: GraphStep): UniquenessState? = readInputFactsOf(step)?.paths

    /** The state after [step] and before a read that runs after its node. */
    internal fun readOutputUniquenessStateOf(step: GraphStep): UniquenessState {
        val beforeRead = if (step.implicitRead == null) beforeReads[step.node] else null
        return (beforeRead ?: outputs[step.node]).joinOverEdgeKinds()
    }
}

/**
 * The number of components in the longest path that an expression or assignment target of [this] graph accesses, and
 * at least one.
 */
context(context: CheckerContext)
private fun ControlFlowGraph.longestPathLength(): Int =
    uniquenessAnalysisSteps.maxOfOrNull { step ->
        when (val element = step.fir) {
            is FirVariableAssignment -> element.lValue.resolveAccessState().height
            is FirExpression -> element.resolveAccessState().height
            else -> 0
        }
    }?.coerceAtLeast(1) ?: 1

/**
 * [this] state with each inferred local that [graph], the body of a local function, captures shared: the enclosing
 * function shares it where the local function is declared (see [GraphUniquenessStatesAnalyzer]).
 */
context(context: CheckerContext)
private fun UniquenessState.sharingInferredCaptures(graph: ControlFlowGraph): UniquenessState {
    if (graph.kind != ControlFlowGraph.Kind.LocalFunction) return this
    return graph.resolveCapturedSymbols().filter { it.hasInferredUniqueness }
        .fold(this) { state, symbol -> state.putChild(symbol, UniquenessState(Uniqueness.Shared)) }
}

private fun ControlFlowGraph.uniquenessStatesAnalyzer(
    context: CheckerContext,
    maxPathLength: Int,
    recordModes: (GraphStep, OperandDecision) -> Unit,
): GraphUniquenessStatesAnalyzer {
    val declaration = declaration
    val ownState = if (declaration is FirFunction) {
        context(context) { EmptyUniquenessState.initializeParametersOf(declaration).sharingInferredCaptures(this) }
    } else {
        EmptyUniquenessState
    }
    val initialState = context(context) { ownState.after(enterNode.stateOfEarlierConstruction()) }

    return GraphUniquenessStatesAnalyzer(
        initialState,
        maxPathLength,
        context,
        ReadOnlyContext.of(this, context),
        context(context) { declaration?.specifiedLambdas().orEmpty() },
        recordModes,
    )
}

/**
 * The state in which the construction code that runs before [this] node leaves the paths, where that code has a graph of its
 * own: the constructor before the first property initializer or `init` block, each of those before the next, and the last
 * before the body of a secondary constructor. It is `null` for a node that no such code precedes.
 */
context(context: CheckerContext)
internal fun CFGNode<*>.stateOfEarlierConstruction(): UniquenessState? =
    previousNodes.filter { earlier ->
        val kind = edgeFrom(earlier).kind
        earlier.owner !== owner && earlier === earlier.owner.exitNode && earlier.owner.isConstructionCode && kind.usedInCfa && !kind.isDead
    }.map { it.owner.resolveUniquenessStateFlows().readOutputUniquenessStateOf(it) }.reduceOrNull { left, right -> left.join(right) }

private val ControlFlowGraph.isConstructionCode: Boolean
    get() = declaration.let { it is FirConstructor || it?.initializationGraph === this }

/** [this] state, with the roots of [earlier] that it has no entry for. */
internal fun UniquenessState.after(earlier: UniquenessState?): UniquenessState =
    earlier?.children.orEmpty().entries.fold(this) { state, (root, entry) -> if (root in state.children) state else state.putChild(root, entry) }

/**
 * The uniqueness state after a step of [this] graph, given the state before it.
 */
context(context: CheckerContext)
internal fun ControlFlowGraph.uniquenessTransfer(flows: UniquenessStateFlows): (GraphStep, UniquenessState) -> UniquenessState {
    // A single node joins nothing, so the truncation length is never used.
    val analyzer = uniquenessStatesAnalyzer(context, maxPathLength = Int.MAX_VALUE) { _, _ -> }
    return { step, state ->
        val facts = flows.readInputFactsOf(step)?.copy(paths = state) ?: UniquenessFlowFacts(state)
        val flow: PathAwareUniquenessStateFlow = persistentMapOf(NormalPath to persistentMapOf(Unit to facts))
        val read = step.implicitRead
        (if (read == null) step.node.accept(analyzer, flow) else analyzer.visitAccess(step, read, flow)).joinOverEdgeKinds()
    }
}

/**
 * The graph whose analysis covers [this] function on its own, or null when the function has no graph or is a lambda
 * called in place, which is analyzed as part of its enclosing function.
 */
val FirFunction.uniquenessAnalysisGraph: ControlFlowGraph?
    get() = controlFlowGraphReference?.controlFlowGraph?.takeUnless { it.extendsLocalFlow }

private val FirSession.graphUniquenessStatesResolver: GraphUniquenessStatesResolver
        by FirSession.sessionComponentAccessor()

/**
 * Resolves the uniqueness-state flow analysis for [this] graph.
 */
context(context: CheckerContext)
fun ControlFlowGraph.resolveUniquenessStateFlows(): UniquenessStateFlows =
    context.session.graphUniquenessStatesResolver.resolveUniquenessStateFlowsOf(this, context)
