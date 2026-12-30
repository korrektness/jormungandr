/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.PersistentSet
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentSetOf
import org.jetbrains.kotlin.fir.analysis.cfa.util.PathAwareControlFlowGraphVisitor
import org.jetbrains.kotlin.fir.analysis.cfa.util.PathAwareControlFlowInfo
import org.jetbrains.kotlin.fir.analysis.cfa.util.merging
import org.jetbrains.kotlin.fir.analysis.cfa.util.previousCfgNodes
import org.jetbrains.kotlin.fir.analysis.cfa.util.transformingValues
import org.jetbrains.kotlin.fir.analysis.cfa.util.traverseToFixedPoint
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.CFGNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.CFGNodeWithSubgraphs
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.ControlFlowGraph
import org.jetbrains.kotlin.formver.facts.GraphStep

/** For each moved path, the steps whose moves of it reach the current point. */
private typealias MoveSites = PersistentMap<Path, PersistentSet<GraphStep>>

private typealias PathAwareMoveSites = PathAwareControlFlowInfo<Path, PersistentSet<GraphStep>>

/**
 * Data-flow analysis that tracks, alongside a finished uniqueness analysis, where each moved path was moved.
 *
 * A path that is moved after a step keeps the sites it had before the step. When it had none, the step is its site if
 * the step moves it, that is, if [transfer] moves it from the state before the step with the path not moved. The input
 * state of a step in a loop already has the paths the loop moves moved, so this test, rather than a comparison of the
 * step's input and output, is what finds a move in a loop. A path that is not moved after a step has no sites.
 *
 * A join that truncates the uniqueness state (see [truncate]) moves a path whose descendants moved without moving it
 * itself. Such a path takes the sites of those descendants.
 */
private class MoveSitesAnalyzer(
    private val uniquenessStateFlows: UniquenessStateFlows,
    private val transfer: (GraphStep, UniquenessState) -> UniquenessState,
    private val reads: Map<CFGNode<*>, FirPropertyAccessExpression>,
    private val recordBeforeRead: (CFGNode<*>, PathAwareMoveSites) -> Unit,
) : PathAwareControlFlowGraphVisitor<Path, PersistentSet<GraphStep>>() {
    override fun mergeInfo(a: MoveSites, b: MoveSites, node: CFGNode<*>): MoveSites =
        a.merging(b) { left, right -> left.addAll(right) }

    override fun visitSubGraph(node: CFGNodeWithSubgraphs<*>, graph: ControlFlowGraph): Boolean =
        graph.extendsLocalFlow

    private fun GraphStep.moves(path: Path): Boolean {
        val input = uniquenessStateFlows.readInputUniquenessStateOf(this) ?: return true
        val substate = input.find(path) ?: return true
        if (substate.data != Uniqueness.Moved) return true
        val unmoved = input.insert(path, substate.copy(data = Uniqueness.Unique))
        return transfer(this, unmoved).find(path)?.data == Uniqueness.Moved
    }

    override fun visitNode(
        node: CFGNode<*>,
        data: PathAwareMoveSites,
    ): PathAwareMoveSites {
        val sites = visitStep(GraphStep(node), data)
        val read = reads[node] ?: return sites
        recordBeforeRead(node, sites)
        return visitStep(GraphStep(node, read), sites)
    }

    private fun visitStep(step: GraphStep, data: PathAwareMoveSites): PathAwareMoveSites {
        val movedPaths = uniquenessStateFlows.readOutputUniquenessStateOf(step).enumerateInconsistentPaths().toList()

        return data.transformingValues { sites ->
            movedPaths.fold(persistentMapOf()) { result, path ->
                val pathSites = sites[path]
                    ?: persistentSetOf<GraphStep>(step).takeIf { step.moves(path) }
                    ?: sites.descendantSitesOf(path)
                if (pathSites != null) result.put(path, pathSites) else result
            }
        }
    }
}

private fun MoveSites.descendantSitesOf(path: Path): PersistentSet<GraphStep>? =
    entries
        .filter { (descendant, _) -> descendant.size > path.size && descendant.subList(0, path.size) == path }
        .fold(persistentSetOf<GraphStep>()) { result, (_, sites) -> result.addAll(sites) }
        .takeIf { it.isNotEmpty() }

/** The sites after each node and, for a node that a read without a node runs after, those before the read in [beforeReads]. */
internal class MoveSiteFlows(
    private val outputs: Map<CFGNode<*>, PathAwareMoveSites>,
    private val beforeReads: Map<CFGNode<*>, PathAwareMoveSites>,
) {
    /** The sites at which [path] was moved on the routes into [step]. */
    fun readInputMoveSitesOf(step: GraphStep, path: Path): Set<GraphStep> =
        if (step.implicitRead != null) beforeReads[step.node].sitesOf(path)
        else step.node.previousCfgNodes.flatMapTo(mutableSetOf()) { outputs[it].sitesOf(path) }

    /** The sites at which [path] was moved on the routes to the end of [node]. */
    fun readOutputMoveSitesOf(node: CFGNode<*>, path: Path): Set<GraphStep> = outputs[node].sitesOf(path)

    private fun PathAwareMoveSites?.sitesOf(path: Path): Set<GraphStep> =
        this?.values?.flatMapTo(mutableSetOf()) { it[path].orEmpty() }.orEmpty()
}

/**
 * Resolves the move sites of the paths moved at each point of [this] graph.
 */
context(context: CheckerContext)
internal fun ControlFlowGraph.resolveMoveSites(uniquenessStateFlows: UniquenessStateFlows): MoveSiteFlows {
    val beforeReads = mutableMapOf<CFGNode<*>, PathAwareMoveSites>()
    val analyzer = MoveSitesAnalyzer(uniquenessStateFlows, uniquenessTransfer(uniquenessStateFlows), implicitReads()) { node, sites ->
        beforeReads[node] = sites
    }
    return MoveSiteFlows(traverseToFixedPoint(analyzer), beforeReads)
}
