/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.fir.expressions.FirExpression

import org.jetbrains.kotlin.formver.facts.GraphStep
import org.jetbrains.kotlin.formver.facts.receiverTemporaryInitializer
import org.jetbrains.kotlin.formver.facts.steps
import org.jetbrains.kotlin.KtFakeSourceElementKind
import org.jetbrains.kotlin.fir.analysis.cfa.util.ControlFlowInfo
import org.jetbrains.kotlin.fir.analysis.cfa.util.PathAwareControlFlowGraphVisitor
import org.jetbrains.kotlin.fir.analysis.cfa.util.PathAwareControlFlowInfo
import org.jetbrains.kotlin.fir.analysis.cfa.util.merging
import org.jetbrains.kotlin.fir.analysis.cfa.util.transformingValues
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import kotlinx.collections.immutable.mutate
import org.jetbrains.kotlin.fir.declarations.FirAnonymousFunction
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.expressions.FirCall
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.EqualityOperatorCallNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.StringConcatenationCallNode
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.InlineStatus
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirReturnExpression
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.AnonymousFunctionCaptureNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.AnonymousObjectEnterNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.AnonymousObjectExpressionExitNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.BlockEnterNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.BlockExitNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.CFGNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.CFGNodeWithSubgraphs
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.ControlFlowGraph
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.DelegatedConstructorCallNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.ExitDefaultArgumentsNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.FunctionCallEnterNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.FunctionCallExitNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.FunctionEnterNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.JumpNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.LocalFunctionDeclarationNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.QualifiedAccessNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.ThrowExceptionNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.VariableAssignmentNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.VariableDeclarationExitNode
import org.jetbrains.kotlin.fir.resolve.dfa.controlFlowGraph
import org.jetbrains.kotlin.fir.resolve.toClassSymbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.formver.locality.plugin.resolveCapturedSymbols
import org.jetbrains.kotlin.formver.readonly.plugin.ReadOnlyContext

private typealias UniquenessStateFlow = ControlFlowInfo<Unit, UniquenessFlowFacts>

internal typealias PathAwareUniquenessStateFlow = PathAwareControlFlowInfo<Unit, UniquenessFlowFacts>

internal fun PathAwareUniquenessStateFlow?.joinFactsOverEdgeKinds(): UniquenessFlowFacts? =
    this?.values?.mapNotNull { it[Unit] }?.reduceOrNull(UniquenessFlowFacts::join)

internal fun PathAwareUniquenessStateFlow?.joinOverEdgeKinds(): UniquenessState =
    joinFactsOverEdgeKinds()?.paths ?: EmptyUniquenessState

/**
 * Whether [this] graph is analyzed as part of the flow of the graph that encloses it: a default argument, or a lambda
 * called in place. The control-flow graph links such a graph into the enclosing flow, with a back edge when it may
 * run more than once.
 */
val ControlFlowGraph.extendsLocalFlow: Boolean
    get() = kind == ControlFlowGraph.Kind.DefaultArgument || kind == ControlFlowGraph.Kind.AnonymousFunctionCalledInPlace

/**
 * Returns the nodes of [this] graph that are analyzed by [GraphUniquenessStatesAnalyzer], including those of the
 * subgraphs that extend its flow.
 */
internal val ControlFlowGraph.uniquenessAnalysisTargetNodes: Sequence<CFGNode<*>>
    get() = nodes.asSequence().flatMap { node ->
        val subGraphs = (node as? CFGNodeWithSubgraphs<*>)?.subGraphs.orEmpty()
        sequenceOf(node) + subGraphs.asSequence()
            .filter { it.extendsLocalFlow }
            .flatMap { it.uniquenessAnalysisTargetNodes }
    }

/** The steps of [uniquenessAnalysisTargetNodes]. */
internal val ControlFlowGraph.uniquenessAnalysisSteps: Sequence<GraphStep>
    get() = steps.asSequence().flatMap { step ->
        val subGraphs = (step.node as? CFGNodeWithSubgraphs<*>)?.takeIf { step.implicitRead == null }?.subGraphs.orEmpty()
        sequenceOf(step) + subGraphs.asSequence()
            .filter { it.extendsLocalFlow }
            .flatMap { it.uniquenessAnalysisSteps }
    }

/**
 * The nodes of [this] graph that create a closure that may run later, with the closure's graph: a lambda that is not
 * inlined, not called in place, not in [specified] and not in [readOnly], or a local function. The analysis shares
 * their captures.
 */
internal fun ControlFlowGraph.laterClosures(
    specified: Set<FirAnonymousFunction>,
    readOnly: ReadOnlyContext,
): List<Pair<CFGNode<*>, ControlFlowGraph>> =
    uniquenessAnalysisTargetNodes.mapNotNull { node ->
        val closure = when (node) {
            is AnonymousFunctionCaptureNode -> node.fir.anonymousFunction.takeIf {
                node.fir !in readOnly && it !in specified && it.inlineStatus != InlineStatus.Inline
            }
            is LocalFunctionDeclarationNode -> node.fir
            else -> null
        }
        val graph = closure?.controlFlowGraphReference?.controlFlowGraph
        if (graph == null || graph.extendsLocalFlow) null else node to graph
    }.toList()

/**
 * Initializes the roots for the receivers, context parameters and value parameters of [function] to their declared
 * uniqueness. The root of a dispatch receiver is the class, and only a receiver that is not shared is a path.
 */
context(context: CheckerContext)
internal fun UniquenessState.initializeParametersOf(function: FirFunction): UniquenessState {
    var state = this
    val receiverClass = function.dispatchReceiverType?.toClassSymbol(context.session)
    val receiverUniqueness = function.symbol.resolveDispatchReceiverUniqueness()
    if (receiverClass != null && function !is FirConstructor && receiverUniqueness != Uniqueness.Shared) {
        state = state.putChild(receiverClass, UniquenessState(receiverUniqueness))
    }
    function.receiverParameter?.let { state = state.putChild(it.symbol, UniquenessState(it.symbol.resolveUniqueness())) }
    for (valueParameter in function.contextParameters + function.valueParameters) {
        state = state.putChild(valueParameter.symbol, UniquenessState(valueParameter.symbol.resolveUniqueness()))
    }
    return state
}

/**
 * Data-flow analyzer that tracks the uniqueness state of paths through a CFG.
 *
 * Assignments and declarations initialize their target paths and move their source paths. A function call moves on entry each
 * operand whose [OperandMode] is not [OperandMode.Read], and restores on exit those that it only lends. A property access that
 * calls an accessor moves its receivers the same way, and so does the call of a superclass constructor or of another constructor
 * of the same class with its arguments. `CallTransfer.kt` holds the rules for the modes.
 *
 * The flow follows the order in which construction runs: the state after a constructor is the state before the first property
 * initializer or `init` block of its class, the state after each of those is the state before the next, and the body of a
 * secondary constructor starts in the state after its delegated call and after the last of them. The code after an object
 * literal starts in the state before the literal.
 *
 * Default arguments and lambdas called in place are analyzed as part of the enclosing flow; a lambda called in place
 * starts with its own parameters at their declared uniqueness.
 *
 * Declarations and calls in [readOnlyContext] move nothing. A receiver temporary of a compound assignment or an increment (see
 * [receiverTemporaryInitializer]) is not tracked: its accesses resolve to its initializer.
 *
 * A join truncates its result to [maxPathLength] components (see [truncate]). An assignment places the source's
 * subtree under the target, so a loop such as `cur.next = acc; acc = cur` would otherwise deepen the state at its head
 * on every pass and never reach a fixed point.
 */
internal class GraphUniquenessStatesAnalyzer(
    private val initialState: UniquenessState,
    private val maxPathLength: Int,
    private val context: CheckerContext,
    private val readOnlyContext: ReadOnlyContext,
    private val specifiedLambdas: Set<FirAnonymousFunction>,
    private val recordDecision: (GraphStep, OperandDecision) -> Unit,
) : PathAwareControlFlowGraphVisitor<Unit, UniquenessFlowFacts>() {
    private fun recordModes(node: CFGNode<*>, modes: OperandModes) = recordDecision(GraphStep(node), OperandDecision(modes))

    override fun mergeInfo(
        a: UniquenessStateFlow,
        b: UniquenessStateFlow,
        node: CFGNode<*>
    ): UniquenessStateFlow =
        a.merging(b) { leftState, rightState ->
            val joined = leftState.join(rightState)
            joined.copy(paths = joined.paths.truncate(maxPathLength))
        }

    private fun UniquenessStateFlow.facts(): UniquenessFlowFacts = this[Unit] ?: UniquenessFlowFacts(initialState)

    private fun UniquenessStateFlow.getOrInitialize(): UniquenessState = facts().paths

    private fun UniquenessStateFlow.withPaths(paths: UniquenessState): UniquenessStateFlow =
        put(Unit, facts().copy(paths = paths))

    override fun visitSubGraph(node: CFGNodeWithSubgraphs<*>, graph: ControlFlowGraph): Boolean {
        return graph.extendsLocalFlow
    }

    override fun visitFunctionEnterNode(
        node: FunctionEnterNode,
        data: PathAwareUniquenessStateFlow
    ): PathAwareUniquenessStateFlow {
        if (node.owner.kind != ControlFlowGraph.Kind.AnonymousFunctionCalledInPlace) return visitNode(node, data)

        return context(context) {
            data.transformingValues { data -> data.withPaths(data.getOrInitialize().initializeParametersOf(node.fir)) }
        }
    }

    override fun visitNode(
        node: CFGNode<*>,
        data: PathAwareUniquenessStateFlow
    ): PathAwareUniquenessStateFlow {
        return data.transformingValues { data -> data.put(Unit, data.facts()) }
    }

    override fun visitAnonymousFunctionCaptureNode(
        node: AnonymousFunctionCaptureNode,
        data: PathAwareUniquenessStateFlow,
    ): PathAwareUniquenessStateFlow {
        val lambda = node.fir.anonymousFunction
        if (node.fir in readOnlyContext) return visitNode(node, data)
        if (lambda !in specifiedLambdas) {
            if (lambda.inlineStatus == InlineStatus.Inline) return visitNode(node, data)
            val graph = lambda.controlFlowGraphReference?.controlFlowGraph
                ?: throw SnaktInternalException(lambda.source, "Lambda has no control-flow graph")
            return shareCaptures(node, graph, data)
        }
        val graph = lambda.controlFlowGraphReference?.controlFlowGraph ?: error("Specified lambda has no CFG")
        return context(context) {
            val captures = graph.resolveCapturedSymbols() + graph.capturedReceivers()
            data.transformingValues { flow ->
                var state = flow.getOrInitialize()
                for (symbol in captures) {
                    val root = state.children[symbol] ?: UniquenessState(symbol.resolveDeclaredUniqueness())
                    val mutable = (symbol as? FirPropertySymbol)?.isVar == true
                    val copied = !mutable && (symbol as? FirVariableSymbol<*>)?.resolvedReturnType?.carriesObject() == false
                    if (!copied && (mutable || root.data <= Uniqueness.Unknown)) {
                        state = state.putChild(symbol, root.copy(data = Uniqueness.Moved))
                    }
                }
                flow.withPaths(state)
            }
        }
    }

    override fun visitLocalFunctionDeclarationNode(
        node: LocalFunctionDeclarationNode,
        data: PathAwareUniquenessStateFlow,
    ): PathAwareUniquenessStateFlow {
        val graph = node.fir.controlFlowGraphReference?.controlFlowGraph
            ?: throw SnaktInternalException(node.fir.source, "Local function has no control-flow graph")
        return shareCaptures(node, graph, data)
    }

    /**
     * Makes each root that [graph], the body of a lambda not called in place or of a local function, captures and the
     * analysis finds owned shared from [node] on. [FunctionCaptureUniquenessChecker] rejects capturing a root annotated
     * as owned.
     */
    private fun shareCaptures(
        node: CFGNode<*>,
        graph: ControlFlowGraph,
        data: PathAwareUniquenessStateFlow,
    ): PathAwareUniquenessStateFlow {
        if (graph.extendsLocalFlow) return visitNode(node, data)
        return context(context) {
            val captures = graph.resolveCapturedSymbols() + graph.capturedReceivers()
            data.transformingValues { flow ->
                var state = flow.getOrInitialize()
                for (symbol in captures) {
                    val root = state.children[symbol] ?: UniquenessState(symbol.resolveDeclaredUniqueness())
                    if (root.data <= Uniqueness.Unknown) state = state.putChild(symbol, root.sharedKeepingMoves())
                }
                val facts = flow.facts()
                val slots = captures.filter { (it as? FirPropertySymbol)?.isVar == true }
                flow.put(Unit, facts.copy(paths = state, capturedSlots = facts.capturedSlots.addAll(slots)))
            }
        }
    }

    /** This state with every path that has not moved `Shared`. */
    private fun UniquenessState.sharedKeepingMoves(): UniquenessState =
        if (data == Uniqueness.Moved) this
        else UniquenessState(Uniqueness.Shared, children.mutate { shared ->
            for ((key, child) in children) shared[key] = child.sharedKeepingMoves()
        })

    override fun visitVariableDeclarationExitNode(
        node: VariableDeclarationExitNode,
        data: PathAwareUniquenessStateFlow
    ): PathAwareUniquenessStateFlow {
        val declaration = node.fir
        if (declaration.symbol.receiverTemporaryInitializer != null ||
            context(context) { declaration.symbol.borrowedViewSource() != null }) return visitNode(node, data)
        val initializer = declaration.initializer
        val leftSymbol = declaration.symbol

        with(context) {
            val rightAccessState = initializer?.resolveAccessState()
            val isWhenSubject = leftSymbol.source?.kind == KtFakeSourceElementKind.WhenGeneratedSubject
            val movesInitializer = !isWhenSubject && declaration !in readOnlyContext
            val sharesInitializer = movesInitializer &&
                    (leftSymbol.hasInferredUniqueness || leftSymbol.resolveDeclaredUniqueness() == Uniqueness.Shared)
            val source = initializer?.takeIf { sharesInitializer }?.wholeInferredLocal()

            return data.transformingValues { data ->
                val uniquenessState = data.getOrInitialize()
                val leftAccessState = EmptyAccessState.putChild(
                    leftSymbol,
                    AccessState(Access.Terminal)
                )
                var newUniquenessState = uniquenessState.assign(leftAccessState, rightAccessState, movesInitializer)
                if (initializer != null && leftSymbol.hasInferredUniqueness) {
                    newUniquenessState = newUniquenessState.weakenInferredLocal(leftSymbol, initializer, data.facts())
                }
                if (source != null) {
                    newUniquenessState = newUniquenessState.shareInferredLocal(source, uniquenessState)
                    if (leftSymbol.hasInferredUniqueness) {
                        newUniquenessState = newUniquenessState.shareInferredLocal(leftSymbol, newUniquenessState)
                    }
                }
                val facts = data.facts()
                data.put(Unit, facts.copy(paths = newUniquenessState, capturedSlots = facts.capturedSlots.remove(leftSymbol)))
            }
        }
    }

    override fun visitVariableAssignmentNode(
        node: VariableAssignmentNode,
        data: PathAwareUniquenessStateFlow
    ): PathAwareUniquenessStateFlow {
        val assignment = node.fir
        with(context) {
            val left = assignment.lValue.resolveAccessState()
            val right = assignment.rValue.resolveAccessState()
            val before = data.joinFactsOverEdgeKinds() ?: UniquenessFlowFacts(initialState)
            val store = assignment.storeModes(readOnlyContext, before, right)
            recordDecision(GraphStep(node), store.decision)
            val target = store.target.inferred
            val source = assignment.rValue.wholeInferredLocal()
            val slot = left.enumeratePaths().singleOrNull()?.singleOrNull()
            return data.transformingValues { flow ->
                val facts = flow.facts()
                var paths = facts.paths.assign(left, right, movesSource = true) { it.passReceiversToAccessor(store.receivers) }
                if (target != null) paths = paths.weakenInferredLocal(target, assignment.rValue, facts)
                val captured = slot?.takeIf { it in facts.capturedSlots }
                if (source != null && (store.sharesSource || captured != null)) {
                    paths = paths.shareInferredLocal(source, facts.paths)
                    if (target != null) paths = paths.shareInferredLocal(target, paths)
                }
                if (captured != null) {
                    val stored = paths.children[captured] ?: UniquenessState(Uniqueness.Shared)
                    paths = paths.putChild(captured, stored.sharedKeepingMoves())
                }
                flow.withPaths(paths)
            }
        }
    }

    override fun visitQualifiedAccessNode(
        node: QualifiedAccessNode,
        data: PathAwareUniquenessStateFlow
    ): PathAwareUniquenessStateFlow = visitAccess(GraphStep(node), node.fir, data)

    /** The flow after [step], which reads [access], given the flow before it. */
    fun visitAccess(
        step: GraphStep, access: FirQualifiedAccessExpression, data: PathAwareUniquenessStateFlow,
    ): PathAwareUniquenessStateFlow = context(context) {
        val fact = data.joinFactsOverEdgeKinds()?.classify(access)
        val modes = access.accessorModes(readOnlyContext, fact)
        recordDecision(step, OperandDecision(modes))
        data.transformingValues { flow ->
            val facts = flow.facts()
            val paths = facts.paths.passReceiversToAccessor(modes)
            flow.put(Unit, facts.copy(paths = paths, accesses = fact?.let { facts.accesses.put(access, it) } ?: facts.accesses))
        }
    }

    context(context: CheckerContext)
    private fun UniquenessState.passReceiversToAccessor(modes: OperandModes): UniquenessState =
        moveTaken(modes).restoreLent(modes.loans(), this)

    /**
     * This state with every operand moved that a call takes with [modes]. The call takes its operands together, so each one is
     * moved as it stands in [this] state, whatever the call does with another operand that reaches it. The call does not take
     * the paths that [ignored] accepts.
     */
    context(context: CheckerContext)
    private fun UniquenessState.moveTaken(
        modes: OperandModes, ignored: (FirExpression, FirBasedSymbol<*>) -> Boolean = { _, _ -> false },
    ): UniquenessState = modes.filter { (_, mode) -> mode != OperandMode.Read }.fold(this) { state, (operand, _) ->
        val access = operand.resolveAccessState()
        state.join(access.copy(children = access.children.mutate { roots -> roots.keys.removeAll { ignored(operand, it) } }).move(this))
    }

    context(context: CheckerContext)
    private fun AccessState.restoreBorrow(state: UniquenessState, before: UniquenessState): UniquenessState =
        enumeratePaths().fold(state) { result, path ->
            val current = result.find(path) ?: return@fold result
            if (current.data != Uniqueness.Moved) result
            else result.insert(path, current.copy(data = before.uniquenessAlong(path)))
        }

    private fun OperandModes.loans(): List<FirExpression> = mapNotNull { (operand, mode) -> operand.takeIf { mode.returnsOperand } }

    context(context: CheckerContext)
    private fun UniquenessState.restoreLent(loans: List<FirExpression>, before: UniquenessState): UniquenessState =
        loans.fold(this) { state, operand -> operand.resolveAccessState().restoreBorrow(state, before) }

    override fun visitEqualityOperatorCallNode(
        node: EqualityOperatorCallNode,
        data: PathAwareUniquenessStateFlow,
    ): PathAwareUniquenessStateFlow = passImplicitOperands(node, data)

    override fun visitStringConcatenationCallNode(
        node: StringConcatenationCallNode,
        data: PathAwareUniquenessStateFlow,
    ): PathAwareUniquenessStateFlow = passImplicitOperands(node, data)

    private fun passImplicitOperands(node: CFGNode<FirCall>, data: PathAwareUniquenessStateFlow): PathAwareUniquenessStateFlow = with(context) {
        val modes = node.fir.implicitOperandModes(node.fir in readOnlyContext)
        recordModes(node, modes)
        data.transformingValues { flow ->
            val before = flow.getOrInitialize()
            flow.withPaths(before.moveTaken(modes).shareInferredLocals(modes, before))
        }
    }

    context(context: CheckerContext)
    private fun UniquenessState.shareInferredLocals(
        modes: OperandModes, before: UniquenessState, dispatchReceiver: FirExpression? = null,
    ): UniquenessState = modes.sharedInferredLocals(dispatchReceiver).fold(this) { state, symbol -> state.shareInferredLocal(symbol, before) }

    override fun visitFunctionCallEnterNode(
        node: FunctionCallEnterNode,
        data: PathAwareUniquenessStateFlow
    ): PathAwareUniquenessStateFlow {
        val call = node.firAsFunctionCallOrNull ?: return visitNode(node, data)
        return with(context) {
            val fact = data.joinFactsOverEdgeKinds()?.classify(call)
            val uncheckedReceiver = call.toResolvedCallableSymbol()?.takeIf { fact?.checked != true }
                ?.let { call.receiverRequiringModelOwnership(it) }
            val modes = call.operandModes(readOnlyContext, fact)
            recordModes(node, modes)
            val loans = modes.loans()
            data.transformingValues { flow ->
                val before = flow.facts()
                val moved = before.paths.moveTaken(modes) { operand, root ->
                    operand === uncheckedReceiver && operand.isOnlyUnownedPropertyRoot(root)
                }
                flow.put(Unit, before.copy(
                    paths = moved.shareInferredLocals(modes, before.paths, call.dispatchReceiver),
                    accesses = if (fact != null) before.accesses.remove(call) else before.accesses,
                    callEntries = if (fact != null || loans.isNotEmpty()) {
                        before.callEntries.put(call, CallEntryFact(before.paths, fact, loans))
                    } else before.callEntries,
                ))
            }
        }
    }

    override fun visitFunctionCallExitNode(
        node: FunctionCallExitNode,
        data: PathAwareUniquenessStateFlow
    ): PathAwareUniquenessStateFlow {
        val call = node.firAsFunctionCallOrNull ?: return visitNode(node, data)
        with(context) {
            return data.transformingValues { data ->
                val facts = data.facts()
                val entry = facts.callEntries[call] ?: return@transformingValues data.withPaths(facts.paths)
                data.put(Unit, facts.copy(
                    paths = facts.paths.restoreLent(entry.loans, entry.paths),
                    accesses = entry.model?.let { facts.accesses.put(call, it) } ?: facts.accesses,
                    callEntries = facts.callEntries.remove(call),
                ))
            }
        }
    }

    override fun visitDelegatedConstructorCallNode(
        node: DelegatedConstructorCallNode,
        data: PathAwareUniquenessStateFlow,
    ): PathAwareUniquenessStateFlow = with(context) {
        val modes = node.fir.operandModes(readOnlyContext)
        recordModes(node, modes)
        val loans = modes.loans()
        data.transformingValues { flow ->
            val before = flow.getOrInitialize()
            flow.withPaths(before.moveTaken(modes).shareInferredLocals(modes, before).restoreLent(loans, before))
        }.also { handOn(node, it) }
    }

    override fun visitAnonymousObjectEnterNode(
        node: AnonymousObjectEnterNode,
        data: PathAwareUniquenessStateFlow,
    ): PathAwareUniquenessStateFlow = visitNode(node, data).also { handOn(node, it) }

    override fun visitAnonymousObjectExpressionExitNode(
        node: AnonymousObjectExpressionExitNode,
        data: PathAwareUniquenessStateFlow,
    ): PathAwareUniquenessStateFlow = resume(node, data) { it is AnonymousObjectEnterNode }

    override fun visitBlockEnterNode(
        node: BlockEnterNode,
        data: PathAwareUniquenessStateFlow,
    ): PathAwareUniquenessStateFlow = resume(node, data) { it is DelegatedConstructorCallNode }

    private val handedOn = mutableMapOf<CFGNode<*>, UniquenessFlowFacts>()

    private fun handOn(node: CFGNode<*>, flow: PathAwareUniquenessStateFlow) {
        handedOn[node] = flow.joinFactsOverEdgeKinds() ?: UniquenessFlowFacts(initialState)
    }

    /**
     * The flow at [node], which the control-flow graph enters from code of another graph: the body of a secondary constructor,
     * which runs after the constructor call that delegates and after the initializers of the class, and the end of an object
     * literal, which runs after the code before the literal. A flow that already has facts keeps them.
     */
    private fun resume(
        node: CFGNode<*>, data: PathAwareUniquenessStateFlow, isSource: (CFGNode<*>) -> Boolean,
    ): PathAwareUniquenessStateFlow = with(context) {
        val before = node.previousNodes.firstOrNull { it.owner === node.owner && isSource(it) }?.let { handedOn[it] }
        val earlier = node.stateOfEarlierConstruction()
        if (before == null && earlier == null) return visitNode(node, data)
        data.transformingValues { flow ->
            if (flow[Unit] != null) return@transformingValues flow
            val facts = before ?: UniquenessFlowFacts(initialState)
            flow.put(Unit, facts.copy(paths = facts.paths.after(earlier)))
        }
    }

    override fun visitExitDefaultArgumentsNode(
        node: ExitDefaultArgumentsNode,
        data: PathAwareUniquenessStateFlow,
    ): PathAwareUniquenessStateFlow {
        val valueParameter = node.fir

        return with(context) {
            data.transformingValues { data ->
                var newUniquenessState = data.getOrInitialize()
                val defaultValue = valueParameter.defaultValue ?: return@transformingValues data
                val valueParameterSymbol = valueParameter.symbol
                val valueParameterPath = listOf(valueParameterSymbol)
                val defaultValueAccessState = defaultValue.resolveAccessState()
                val defaultValueUniquenessState = defaultValueAccessState.projectTerminalUniquenessState(newUniquenessState)
                newUniquenessState = newUniquenessState.insert(valueParameterPath, defaultValueUniquenessState)
                newUniquenessState = defaultValueAccessState.move(newUniquenessState)
                data.withPaths(newUniquenessState)
            }
        }
    }

    override fun visitBlockExitNode(
        node: BlockExitNode,
        data: PathAwareUniquenessStateFlow,
    ): PathAwareUniquenessStateFlow = context(context) {
        val lambda = node.owner.declaration as? FirAnonymousFunction
        if (node.owner.kind != ControlFlowGraph.Kind.AnonymousFunctionCalledInPlace || lambda?.body !== node.fir ||
            !lambda.returnTypeRef.coneType.carriesObject()
        ) return@context visitNode(node, data)

        val tail = node.fir.statements.lastOrNull() as? FirExpression ?: return@context visitNode(node, data)
        val result = when (tail) {
            is FirReturnExpression -> if (tail.source?.kind is KtFakeSourceElementKind.ImplicitReturn) tail.result else null
            else -> tail.takeIf { lambda.isLambda }
        }?.takeUnless { it in readOnlyContext } ?: return@context visitNode(node, data)
        moveReturned(result, data)
    }

    context(context: CheckerContext)
    private fun moveReturned(result: FirExpression, data: PathAwareUniquenessStateFlow): PathAwareUniquenessStateFlow {
        val access = result.resolveAccessState()
        return data.transformingValues { data -> data.withPaths(access.move(data.getOrInitialize())) }
    }

    override fun visitJumpNode(
        node: JumpNode,
        data: PathAwareUniquenessStateFlow,
    ): PathAwareUniquenessStateFlow {
        val returned = node.fir as? FirReturnExpression ?: return data
        return context(context) { moveReturned(returned.result, data) }
    }

    override fun visitThrowExceptionNode(
        node: ThrowExceptionNode,
        data: PathAwareUniquenessStateFlow,
    ): PathAwareUniquenessStateFlow {
        val throwExpression = node.fir

        return with (context) {
            data.transformingValues { data ->
                var newUniquenessState = data.getOrInitialize()
                val exceptionAccessState = throwExpression.exception.resolveAccessState()
                newUniquenessState = exceptionAccessState.move(newUniquenessState)

                data.withPaths(newUniquenessState)
            }
        }
    }
}

/** Runs [analyzer] on each node and then on the read of [reads] that runs after it, and gives [recordBeforeRead] the flow between the two. */
internal class StepwiseUniquenessAnalyzer(
    private val analyzer: GraphUniquenessStatesAnalyzer,
    private val reads: Map<CFGNode<*>, FirPropertyAccessExpression>,
    private val recordBeforeRead: (CFGNode<*>, PathAwareUniquenessStateFlow) -> Unit,
) : PathAwareControlFlowGraphVisitor<Unit, UniquenessFlowFacts>() {
    override fun mergeInfo(a: UniquenessStateFlow, b: UniquenessStateFlow, node: CFGNode<*>): UniquenessStateFlow =
        analyzer.mergeInfo(a, b, node)

    override fun visitSubGraph(node: CFGNodeWithSubgraphs<*>, graph: ControlFlowGraph): Boolean = analyzer.visitSubGraph(node, graph)

    override fun visitNode(node: CFGNode<*>, data: PathAwareUniquenessStateFlow): PathAwareUniquenessStateFlow {
        val flow = node.accept(analyzer, data)
        val read = reads[node] ?: return flow
        recordBeforeRead(node, flow)
        return analyzer.visitAccess(GraphStep(node, read), read, flow)
    }
}

/** The reads of [uniquenessAnalysisSteps] that have no node, each by the node that it runs after. */
internal fun ControlFlowGraph.implicitReads(): Map<CFGNode<*>, FirPropertyAccessExpression> =
    uniquenessAnalysisSteps.mapNotNull { step -> step.implicitRead?.let { step.node to it } }.toMap()
