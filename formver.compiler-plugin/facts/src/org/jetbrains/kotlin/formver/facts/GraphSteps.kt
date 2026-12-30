/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.facts

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.expressions.FirImplicitInvokeCall
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirSmartCastExpression
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.CFGNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.ControlFlowGraph
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.FunctionCallArgumentsExitNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.FunctionCallEnterNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.QualifiedAccessNode
import org.jetbrains.kotlin.formver.common.SnaktInternalException

/**
 * A step of a control-flow graph: [node] itself or, with an [implicitRead], a read that has no node in the graph and runs
 * directly after [node].
 */
data class GraphStep(val node: CFGNode<*>, val implicitRead: FirPropertyAccessExpression? = null) {
    val fir: FirElement get() = implicitRead ?: node.fir

    /** The read that this step makes, or `null` for a step of another kind. */
    val access: FirQualifiedAccessExpression? get() = implicitRead ?: (node as? QualifiedAccessNode)?.fir
}

/** The steps of [this] graph without those of its subgraphs, in the order of its nodes. */
val ControlFlowGraph.steps: List<GraphStep>
    get() {
        val reads = implicitInvokeReads()
        return nodes.flatMap { node -> listOfNotNull(GraphStep(node), reads[node]?.let { GraphStep(node, it) }) }
    }

/**
 * The reads of `f` in the calls `f(x)` and `a.f(x)` of a value `f`, for which Kotlin makes no node, each by the node that it
 * runs after: the last one of its receiver `a`, or the start of the call without one. The arguments run after the read.
 */
private fun ControlFlowGraph.implicitInvokeReads(): Map<CFGNode<*>, FirPropertyAccessExpression> {
    val calls = nodes.filterIsInstance<FunctionCallEnterNode>().filter { it.fir is FirImplicitInvokeCall }
    if (calls.isEmpty()) return emptyMap()
    val readsWithNode = nodes.filterIsInstance<QualifiedAccessNode>().mapTo(mutableSetOf()) { it.fir }
    return calls.mapNotNull { node ->
        val read = (node.fir as FirImplicitInvokeCall).calledRead?.takeIf { it !in readsWithNode } ?: return@mapNotNull null
        val receiverExit = node.previousNodes.filterIsInstance<FunctionCallArgumentsExitNode>().singleOrNull()?.explicitReceiverExitNode
            ?: throw SnaktInternalException(node.fir.source, "Call of a function value has no node before its arguments.")
        receiverExit to read
    }.toMap()
}

private val FirImplicitInvokeCall.calledRead: FirPropertyAccessExpression?
    get() {
        var called = explicitReceiver
        while (called is FirSmartCastExpression) called = called.originalExpression
        return called as? FirPropertyAccessExpression
    }
