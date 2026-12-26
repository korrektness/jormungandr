/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.common.externalSpecificationSymbol
import org.jetbrains.kotlin.formver.locality.plugin.resolveLocality
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.formver.intrinsics.plugin.isPrimitiveArrayElementAccess
import org.jetbrains.kotlin.formver.intrinsics.plugin.isGenericArrayElementAccess
import org.jetbrains.kotlin.formver.intrinsics.plugin.isGenericArraySet
import org.jetbrains.kotlin.formver.intrinsics.plugin.ArrayBulk
import org.jetbrains.kotlin.formver.intrinsics.plugin.arrayBulk
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.formver.intrinsics.plugin.isPrimitiveArrayLoop
import org.jetbrains.kotlin.formver.intrinsics.plugin.isCollectionLoop
import org.jetbrains.kotlin.formver.intrinsics.plugin.isLoopAccumulator

import org.jetbrains.kotlin.formver.locality.plugin.implicitlyKeptOperands
import org.jetbrains.kotlin.formver.locality.plugin.lentReceivers
import org.jetbrains.kotlin.formver.locality.plugin.receiverTemporaryInitializer
import org.jetbrains.kotlin.formver.intrinsics.plugin.stringBuilderIntrinsic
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
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirReturnExpression
import org.jetbrains.kotlin.fir.expressions.allReceiverExpressions
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.AnonymousFunctionCaptureNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.BlockExitNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.CFGNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.CFGNodeWithSubgraphs
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.ControlFlowGraph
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
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.locality.plugin.Locality
import org.jetbrains.kotlin.formver.locality.plugin.QualifiedAccessArgumentLocalitiesMapper
import org.jetbrains.kotlin.formver.locality.plugin.resolveCapturedSymbols
import org.jetbrains.kotlin.formver.readonly.plugin.ReadOnlyContext
import org.jetbrains.kotlin.formver.readonly.plugin.isPureCall
import org.jetbrains.kotlin.formver.readonly.plugin.isPure
import org.jetbrains.kotlin.formver.type.plugin.CallArgumentTypeFactsMapper

typealias UniquenessStateFlow = ControlFlowInfo<Unit, UniquenessFlowFacts>

typealias PathAwareUniquenessStateFlow = PathAwareControlFlowInfo<Unit, UniquenessFlowFacts>

fun PathAwareUniquenessStateFlow?.joinFactsOverEdgeKinds(): UniquenessFlowFacts? =
    this?.values?.mapNotNull { it[Unit] }?.reduceOrNull(UniquenessFlowFacts::join)

fun PathAwareUniquenessStateFlow?.joinOverEdgeKinds(): UniquenessState =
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
val ControlFlowGraph.uniquenessAnalysisTargetNodes: Sequence<CFGNode<*>>
    get() = nodes.asSequence().flatMap { node ->
        val subGraphs = (node as? CFGNodeWithSubgraphs<*>)?.subGraphs.orEmpty()
        sequenceOf(node) + subGraphs.asSequence()
            .filter { it.extendsLocalFlow }
            .flatMap { it.uniquenessAnalysisTargetNodes }
    }

/**
 * The nodes of [this] graph that create a closure that may run later, with the closure's graph: a lambda that is not
 * inlined, not called in place, not in [specified] and not in [readOnly], or a local function. The analysis shares
 * their captures.
 */
fun ControlFlowGraph.laterClosures(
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
fun UniquenessState.initializeParametersOf(function: FirFunction): UniquenessState {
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
 * Assignments and declarations initialize their target paths and move their source paths. Function calls move all
 * passed paths on entry, and restore paths whose corresponding parameters are local on exit. A property access that
 * calls an accessor moves its receivers the same way.
 *
 * Default arguments and lambdas called in place are analyzed as part of the enclosing flow; a lambda called in place
 * starts with its own parameters at their declared uniqueness.
 *
 * Calls to `@Pure` functions with a value result, element accesses of a modelled primitive array, `StringBuilder` intrinsics, and
 * declarations and calls in [readOnlyContext], move nothing. A `@Pure` function with another result may return an object that it
 * takes. A receiver temporary of a compound assignment or an increment (see [receiverTemporaryInitializer]) is not tracked: its
 * accesses resolve to its initializer.
 *
 * A join truncates its result to [maxPathLength] components (see [truncate]). An assignment places the source's
 * subtree under the target, so a loop such as `cur.next = acc; acc = cur` would otherwise deepen the state at its head
 * on every pass and never reach a fixed point.
 */
class GraphUniquenessStatesAnalyzer(
    private val initialState: UniquenessState,
    private val maxPathLength: Int,
    private val context: CheckerContext,
    private val callArgumentLocalitiesMapper: CallArgumentTypeFactsMapper<Locality>,
    private val readOnlyContext: ReadOnlyContext,
    private val specifiedLambdas: Set<FirAnonymousFunction>,
) : PathAwareControlFlowGraphVisitor<Unit, UniquenessFlowFacts>() {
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

    private val FirFunctionCall.movesArguments: Boolean
        get() = this !in readOnlyContext && !(isPureCall(context.session) && !hasObjectResult && !hasImplicitlyKeptArgument) && !isPrimitiveArrayElementAccess(context.session) &&
                !isGenericArrayElementAccess(context.session) &&
                !isPrimitiveArrayLoop(context.session) && !isCollectionLoop(context.session) &&
                arrayBulk(context.session) == null && stringBuilderIntrinsic(context.session) == null

    private val FirFunctionCall.hasImplicitlyKeptArgument: Boolean
        get() = context(context) { implicitlyKeptOperands().isNotEmpty() }

    private val FirQualifiedAccessExpression.hasObjectResult: Boolean
        get() = context(context) { resolvedType.carriesObject() }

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
        val leftValue = assignment.lValue
        val rightValue = assignment.rValue

        with(context) {
            val leftAccessState = leftValue.resolveAccessState()

            return data.transformingValues { data ->
                val uniquenessState = data.getOrInitialize()
                val rightAccessState = rightValue.resolveAccessState()
                var newUniquenessState = uniquenessState.assign(leftAccessState, rightAccessState, movesSource = true) {
                    if (leftValue is FirQualifiedAccessExpression) it.passReceiversToAccessor(leftValue) else it
                }
                val target = leftValue.wholeInferredLocal()
                if (target != null) {
                    newUniquenessState = newUniquenessState.weakenInferredLocal(target, rightValue, data.facts())
                }
                val source = rightValue.wholeInferredLocal()
                val storesShared = !leftValue.storesOnlyUnique(context.session) && leftValue.resolveUniqueness() == Uniqueness.Shared
                if (source != null && (target != null || storesShared)) {
                    newUniquenessState = newUniquenessState.shareInferredLocal(source, uniquenessState)
                    if (target != null) newUniquenessState = newUniquenessState.shareInferredLocal(target, newUniquenessState)
                }
                val slot = leftAccessState.enumeratePaths().singleOrNull()?.singleOrNull()
                    ?.takeIf { it in data.facts().capturedSlots }
                if (slot != null) {
                    source?.let { newUniquenessState = newUniquenessState.shareInferredLocal(it, uniquenessState) }
                    val stored = newUniquenessState.children[slot] ?: UniquenessState(Uniqueness.Shared)
                    newUniquenessState = newUniquenessState.putChild(slot, stored.sharedKeepingMoves())
                }
                data.withPaths(newUniquenessState)
            }
        }
    }

    override fun visitQualifiedAccessNode(
        node: QualifiedAccessNode,
        data: PathAwareUniquenessStateFlow
    ): PathAwareUniquenessStateFlow = context(context) {
        val access = node.fir
        val fact = data.joinFactsOverEdgeKinds()?.classify(access)
        data.transformingValues { flow ->
            val facts = flow.facts()
            val paths = facts.paths.passReceiversToAccessor(access)
            flow.put(Unit, facts.copy(paths = paths, accesses = fact?.let { facts.accesses.put(access, it) } ?: facts.accesses))
        }
    }

    /**
     * Moves the receivers that [access] passes to an accessor call, as at a function call. An access that calls no
     * accessor leaves [this] unchanged.
     */
    context(context: CheckerContext)
    private fun UniquenessState.passReceiversToAccessor(access: FirQualifiedAccessExpression): UniquenessState {
        if (access in readOnlyContext || access.stringBuilderIntrinsic(context.session) != null) return this
        val property = access.accessorCallProperty(context.session) ?: return this
        if (property.isPure(context.session) && !access.hasObjectResult) return this
        var newUniquenessState = this
        for (receiver in access.allReceiverExpressions) {
            newUniquenessState = receiver.resolveAccessState().move(newUniquenessState)
        }
        return newUniquenessState.restoreBorrowedReceivers(access, this)
    }

    context(context: CheckerContext)
    private fun AccessState.restoreBorrow(state: UniquenessState, before: UniquenessState): UniquenessState =
        enumeratePaths().fold(state) { result, path ->
            val current = result.find(path) ?: return@fold result
            if (current.data != Uniqueness.Moved) result
            else result.insert(path, current.copy(data = before.uniquenessAlong(path)))
        }

    context(context: CheckerContext)
    private fun UniquenessState.restoreBorrowedReceivers(
        access: FirQualifiedAccessExpression,
        before: UniquenessState,
        except: FirExpression? = null,
    ): UniquenessState {
        var state = this
        for ((argument, locality) in QualifiedAccessArgumentLocalitiesMapper.mapArgumentTypeFactsOf(access)) {
            if (argument !== except && locality == Locality.Local) {
                state = argument.resolveAccessState().restoreBorrow(state, before)
            }
        }
        return state
    }

    override fun visitEqualityOperatorCallNode(
        node: EqualityOperatorCallNode,
        data: PathAwareUniquenessStateFlow,
    ): PathAwareUniquenessStateFlow = passKeptOperands(node, implicitlyKept(node.fir), data)

    override fun visitStringConcatenationCallNode(
        node: StringConcatenationCallNode,
        data: PathAwareUniquenessStateFlow,
    ): PathAwareUniquenessStateFlow = passKeptOperands(node, implicitlyKept(node.fir), data)

    private fun implicitlyKept(call: FirCall): List<FirExpression> =
        if (call in readOnlyContext) emptyList() else context(context) { call.implicitlyKeptOperands() }

    /** Moves [operands], as at a function call whose parameters neither own nor borrow them. */
    private fun passKeptOperands(
        node: CFGNode<*>,
        operands: List<FirExpression>,
        data: PathAwareUniquenessStateFlow,
    ): PathAwareUniquenessStateFlow = with(context) {
        if (operands.isEmpty()) return visitNode(node, data)
        val sharedLocals = operands.mapNotNull { it.wholeInferredLocal() }
        data.transformingValues { flow ->
            val before = flow.getOrInitialize()
            var paths = operands.fold(before) { state, operand -> operand.resolveAccessState().move(state) }
            for (symbol in sharedLocals) paths = paths.shareInferredLocal(symbol, before)
            flow.withPaths(paths)
        }
    }

    override fun visitFunctionCallEnterNode(
        node: FunctionCallEnterNode,
        data: PathAwareUniquenessStateFlow
    ): PathAwareUniquenessStateFlow {
        val call = node.firAsFunctionCallOrNull ?: return visitNode(node, data)
        if (call !in readOnlyContext && (call.isGenericArraySet(context.session) ||
                    call.arrayBulk(context.session) == ArrayBulk.Fill)) {
            val parameterName = if (call.arrayBulk(context.session) == ArrayBulk.Fill) "element" else "value"
            val value = call.resolvedArgumentMapping!!.entries.single { it.value.name.asString() == parameterName }.key
            return with(context) {
                data.transformingValues { flow ->
                    flow.withPaths(value.resolveAccessState().move(flow.getOrInitialize()))
                }
            }
        }
        if (call !in readOnlyContext) {
            val accumulator = call.resolvedArgumentMapping?.entries?.singleOrNull { it.value.symbol.isLoopAccumulator(context.session) }?.key
            if (accumulator != null) return passKeptOperands(node, listOf(accumulator), data)
        }
        return with(context) {
            val input = data.joinFactsOverEdgeKinds()
            val fact = input?.classify(call)
            val receiver = call.toResolvedCallableSymbol()?.let { call.receiverRequiringModelOwnership(it) }
            val sharedLocals = if (call.movesArguments) {
                call.sharedInferredLocals(callArgumentLocalitiesMapper, receiver.takeIf { fact?.checked == true })
            } else emptySet()
            data.transformingValues { flow ->
                val before = flow.facts()
                var paths = before.paths
                if (call.movesArguments) {
                    for (operand in call.lentReceivers(context.session) + call.arguments) {
                        val access = operand.resolveAccessState()
                        val movable = if (operand === receiver && fact?.checked != true) {
                            access.copy(children = access.children.mutate { roots ->
                                roots.keys.removeAll { operand.isOnlyUnownedPropertyRoot(it) }
                            })
                        } else access
                        paths = movable.move(paths)
                    }
                    for (symbol in sharedLocals) paths = paths.shareInferredLocal(symbol, before.paths)
                }
                flow.put(Unit, before.copy(
                    paths = paths,
                    accesses = if (fact != null) before.accesses.remove(call) else before.accesses,
                    callEntries = if (call.movesArguments || fact != null) {
                        before.callEntries.put(call, CallEntryFact(before.paths, fact))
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
            val callee = call.toResolvedCallableSymbol()
            val gatedReceiver = callee?.let { call.receiverRequiringModelOwnership(it) }
            val gatedExtension = gatedReceiver?.takeIf { it === call.extensionReceiver }
            val modelBorrowsExtension = gatedExtension != null && callee.externalSpecificationSymbol(context.session)
                ?.receiverParameterSymbol?.resolveLocality() == Locality.Local
            return data.transformingValues { data ->
                val facts = data.facts()
                val entry = facts.callEntries[call] ?: return@transformingValues data.withPaths(facts.paths)
                val checked = entry.model?.checked == true
                var paths = facts.paths
                if (call.movesArguments) {
                    paths = paths.restoreBorrowedReceivers(call, entry.paths, gatedExtension)
                    if (checked && gatedExtension != null && modelBorrowsExtension) {
                        paths = gatedExtension.resolveAccessState().restoreBorrow(paths, entry.paths)
                    }
                    for ((argument, locality) in callArgumentLocalitiesMapper.mapArgumentTypeFactsOf(call)) {
                        if (locality == Locality.Local) paths = argument.resolveAccessState().restoreBorrow(paths, entry.paths)
                    }
                }
                data.put(Unit, facts.copy(
                    paths = paths,
                    accesses = entry.model?.let { facts.accesses.put(call, it) } ?: facts.accesses,
                    callEntries = facts.callEntries.remove(call),
                ))
            }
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
