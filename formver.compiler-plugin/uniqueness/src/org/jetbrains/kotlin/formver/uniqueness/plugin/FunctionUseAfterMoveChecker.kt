package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.fir.resolve.dfa.cfg.ControlFlowGraph
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.StringConcatenationCallNode
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.formver.facts.keyKeptBeforeDefault
import org.jetbrains.kotlin.KtFakeSourceElementKind
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.formver.common.*
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.formver.facts.initializationGraph
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirBasicDeclarationChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirFunctionChecker
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.AnonymousFunctionCaptureNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.CFGNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.ExitSafeCallNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.FunctionCallEnterNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.QualifiedAccessNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.VariableAssignmentNode
import org.jetbrains.kotlin.fir.resolve.dfa.controlFlowGraph
import org.jetbrains.kotlin.formver.locality.plugin.resolveCapturedSymbols
import org.jetbrains.kotlin.formver.readonly.plugin.ReadOnlyContext

/**
 * Resolves path accesses and assignment targets at this CFG node.
 */
private fun CFGNode<*>.resolveAccess(): FirExpression? =
    when (this) {
        is QualifiedAccessNode -> fir
        is ExitSafeCallNode -> fir
        is VariableAssignmentNode -> fir.lValue
        else -> null
    }

private data class NodeAccess(val node: CFGNode<*>, val expression: FirExpression, val source: KtSourceElement?)

/** Implicit context arguments have no access node of their own in the CFG. */
private fun CFGNode<*>.resolveAccesses(): Sequence<NodeAccess> = sequence {
    val access = resolveAccess()
    if (access != null) yield(NodeAccess(this@resolveAccesses, access, access.source))
    val qualified = when (this@resolveAccesses) {
        is FunctionCallEnterNode -> firAsFunctionCallOrNull
        else -> access as? FirQualifiedAccessExpression
    } ?: return@sequence
    for (argument in qualified.contextArguments) {
        if (argument.source?.kind is KtFakeSourceElementKind.ImplicitContextParameterArgument) {
            yield(NodeAccess(this@resolveAccesses, argument, qualified.source))
        }
    }
}

private fun UniquenessState?.isMovedAt(path: Path): Boolean =
    this?.find(path)?.data == Uniqueness.Moved

/**
 * Whether [this] access goes through an implicit `this`, which has no CFG node of its own to report a moved `this` at.
 */
private val FirExpression.hasImplicitThisReceiver: Boolean
    get() = ((this as? FirQualifiedAccessExpression)?.dispatchReceiver as? FirThisReceiverExpression)?.isImplicit == true

private data class EarlyAccess(val path: Path, val keptBy: Pair<CFGNode<*>, KtSourceElement?>, val access: KtSourceElement?)

private fun FirElement.qualifiedAccesses(): List<FirQualifiedAccessExpression> = buildList {
    accept(object : FirVisitorVoid() {
        override fun visitElement(element: FirElement) {
            if (element is FirQualifiedAccessExpression) add(element)
            element.acceptChildren(this)
        }
    })
}

/** Operands of [node], in the order in which they run, of which a call that runs before the next one may keep each of [kept]. */
private data class InterleavedOperands(val node: CFGNode<*>, val operands: List<FirExpression>, val kept: List<FirExpression>)

context(context: CheckerContext)
private fun CFGNode<*>.interleavedOperands(flows: Lazy<UniquenessStateFlows>): InterleavedOperands? = when (this) {
    is StringConcatenationCallNode -> {
        val modes = flows.value.operandDecisions.getValue(this).modes
        InterleavedOperands(this, fir.argumentList.arguments, modes.mapNotNull { (part, mode) -> part.takeIf { mode == OperandMode.MayKeep } })
    }
    is FunctionCallEnterNode -> firAsFunctionCallOrNull?.keyKeptBeforeDefault()?.let { (key, default) ->
        InterleavedOperands(this, listOf(key, default), listOfNotNull(key.takeIf { it.wholeInferredLocal() == null }))
    }
    else -> null
}

/**
 * The accesses in a part of a string template to a path that the `toString` of an earlier part may keep, and those in the
 * function that `getOrPut` runs for a missing value to a path of the key. That call may run before the access, while the
 * flow graph moves the path only after the last operand.
 */
context(context: CheckerContext)
private fun ControlFlowGraph.accessesAfterImplicitCall(flows: Lazy<UniquenessStateFlows>): List<EarlyAccess> {
    val readOnly = ReadOnlyContext.of(this, context)
    val nodes = uniquenessAnalysisTargetNodes.filterNot { it.isDead }.toList()
    return nodes.filterNot { it.fir in readOnly }.mapNotNull { it.interleavedOperands(flows) }.flatMap { interleaved ->
        val node = interleaved.node
        val kept = interleaved.kept
        val parts = interleaved.operands
        parts.withIndex().filter { (_, part) -> kept.any { it === part } }.flatMap { (index, part) ->
            val inPart = part.qualifiedAccesses().toSet<FirElement>()
            val state = flows.value.readInputUniquenessStateOf(nodes.firstOrNull { it.fir in inPart } ?: node)
            val owned = part.resolveAccessState().enumeratePaths()
                .filter { state != null && state.uniquenessAlong(it) != Uniqueness.Shared }.toList()
            parts.drop(index + 1).flatMap { it.qualifiedAccesses() }.flatMap { access ->
                val paths = access.resolveAccessState().enumeratePaths().toList()
                owned.filter { path -> paths.any { it.size >= path.size && it.subList(0, path.size) == path } }
                    .map { EarlyAccess(it, node to part.source, access.source) }
            }
        }
    }
}

/**
 * Checks that expressions do not read paths that have already been moved.
 *
 * Each moved path is reported once for the moves that reach it, at its first access in source order, and the report
 * retains those move locations. Later accesses to the same path after the same moves are not reported again.
 */
internal object FunctionUseAfterMoveChecker : FirFunctionChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirFunction) {
        declaration.uniquenessAnalysisGraph?.let { checkUseAfterMove(declaration, it) }
    }
}

/** [FunctionUseAfterMoveChecker] for the initializer of a member property, a superinterface delegate and an `init` block. */
internal object InitializerUseAfterMoveChecker : FirBasicDeclarationChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirDeclaration) {
        declaration.memberInitializationGraph?.let { checkUseAfterMove(declaration, it) }
    }
}

/**
 * The graph of the code that [this] member of a class or a file runs when it is initialized, or `null` for a function, a local
 * property and a declaration that runs none.
 */
internal val FirDeclaration.memberInitializationGraph: ControlFlowGraph?
    get() = when (this) {
        is FirFunction -> null
        is FirProperty -> takeUnless { it.symbol.isLocal }?.initializationGraph
        else -> initializationGraph
    }

context(context: CheckerContext, reporter: DiagnosticReporter)
private fun checkUseAfterMove(declaration: FirDeclaration, graph: ControlFlowGraph) {
    val uniquenessStateFlows = lazy { graph.resolveUniquenessStateFlows() }
    val moveSites by lazy { graph.resolveMoveSites(uniquenessStateFlows.value) }
    val reported = mutableSetOf<Pair<Path, Set<CFGNode<*>>>>()

    val accesses = graph.uniquenessAnalysisTargetNodes
        .filterNot { it.isDead }
        .flatMap { it.resolveAccesses() }
        .sortedBy { it.source?.startOffset }

    for ((node, accessExpression, source) in accesses) {
        val accessState = accessExpression.resolveAccessState()
        val uniquenessState = uniquenessStateFlows.value.readInputUniquenessStateOf(node)

        for (accessedPath in accessState.enumeratePaths()) {
            val path = accessedPath.takeIf { uniquenessState.isMovedAt(it) }
                ?: accessedPath.take(1).takeIf { accessExpression.hasImplicitThisReceiver && uniquenessState.isMovedAt(it) }
                ?: continue
            val sites = moveSites.readInputMoveSitesOf(node, path)
            if (node is VariableAssignmentNode && accessExpression === node.fir.lValue &&
                sites.none { it is AnonymousFunctionCaptureNode }) continue
            if (reported.add(path to sites)) {
                reporter.reportFailure(movedAccessFailure(source, path, sites.mapNotNull { it.fir.source }))
            }
        }
    }

    for ((path, keptBy, access) in graph.accessesAfterImplicitCall(uniquenessStateFlows)) {
        if (reported.add(path to setOf(keptBy.first))) {
            reporter.reportFailure(movedAccessFailure(access, path, listOfNotNull(keptBy.second)))
        }
    }

    val specified = declaration.specifiedLambdas()
    val specifiedClosures = graph.uniquenessAnalysisTargetNodes.filterIsInstance<AnonymousFunctionCaptureNode>()
        .filter { it.fir.anonymousFunction in specified }
        .map { it to (it.fir.anonymousFunction.controlFlowGraphReference?.controlFlowGraph ?: error("Specified lambda has no CFG")) }
    for ((node, captures) in specifiedClosures + graph.laterClosures(specified, ReadOnlyContext.of(graph, context))) {
        if (node.isDead) continue
        val input = uniquenessStateFlows.value.readInputUniquenessStateOf(node)
        for (symbol in captures.resolveCapturedSymbols() + captures.capturedReceivers()) {
            val root = input?.children?.get(symbol) ?: continue
            for (moved in root.enumerateInconsistentPaths(includeRoot = true)) {
                val path = listOf(symbol) + moved
                val sites = moveSites.readInputMoveSitesOf(node, path)
                if (reported.add(path to sites)) {
                    reporter.reportFailure(movedAccessFailure(node.fir.source, path, sites.mapNotNull { it.fir.source }))
                }
            }
        }
    }
}
