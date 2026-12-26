/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.formver.locality.plugin.initializationGraph
import org.jetbrains.kotlin.AbstractKtSourceElement
import org.jetbrains.kotlin.diagnostics.DiagnosticContext
import org.jetbrains.kotlin.diagnostics.KtDiagnostic
import org.jetbrains.kotlin.diagnostics.PendingDiagnosticReporter
import org.jetbrains.kotlin.diagnostics.Severity
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContextForProvider
import org.jetbrains.kotlin.fir.analysis.checkers.context.PersistentCheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.DeclarationCheckersDiagnosticComponent
import org.jetbrains.kotlin.fir.analysis.checkers.expression.ExpressionCheckersDiagnosticComponent
import org.jetbrains.kotlin.fir.analysis.checkers.type.TypeCheckersDiagnosticComponent
import org.jetbrains.kotlin.fir.analysis.collectors.AbstractDiagnosticCollectorVisitor
import org.jetbrains.kotlin.fir.analysis.collectors.components.AbstractDiagnosticCollectorComponent
import org.jetbrains.kotlin.fir.analysis.extensions.FirAdditionalCheckersExtension
import org.jetbrains.kotlin.fir.caches.firCachesFactory
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.declarations.FirField
import org.jetbrains.kotlin.fir.declarations.FirFile
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.utils.isInline
import org.jetbrains.kotlin.fir.expressions.FirAnonymousFunctionExpression
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.ControlFlowGraph
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirDoWhileLoop
import org.jetbrains.kotlin.fir.expressions.FirLoop
import org.jetbrains.kotlin.fir.extensions.FirExtensionSessionComponent
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.CFGNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.DelegatedConstructorCallNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.AnonymousObjectEnterNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.FunctionCallEnterNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.VariableAssignmentNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.StringConcatenationCallNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.EqualityOperatorCallNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.QualifiedAccessNode
import org.jetbrains.kotlin.fir.resolve.providers.firProvider
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.declarations.primaryConstructorIfAny
import org.jetbrains.kotlin.fir.resolve.dfa.controlFlowGraph
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.visitors.FirVisitor
import org.jetbrains.kotlin.formver.locality.plugin.localityCheckerFactories
import org.jetbrains.kotlin.formver.readonly.plugin.ReadOnlyContext

/**
 * Uniqueness facts about one function or construction initializer with no uniqueness or locality diagnostic.
 *
 * States are read from the uniqueness-state flow analysis of the declaration's control-flow graph. An element with no
 * CFG node of its own gets the state before the nearest enclosing element that has one.
 *
 * The facts about a call, a property access or an assignment in the superclass arguments of an object literal come from the
 * analysis of the literal's constructor, whose graph holds those arguments.
 */
class FunctionUniquenessAnalysis internal constructor(
    private val context: CheckerContext,
    private val statesBefore: Map<FirElement, UniquenessState>,
    private val statesAfter: Map<FirElement, UniquenessState>,
    private val accesses: Map<FirElement, AnalysisAccessFacts>,
) {
    /** The facts on entry to the call or property access, after operand evaluation and before transfer. */
    fun accessInput(access: FirElement): UniquenessFlowFacts? = accesses[access]?.input

    /** The recorded operand transfer for [call], if any. A transfer can have no operands. */
    fun callTransfer(call: FirElement): CallTransfer? = accesses[call]?.transfer

    /**
     * Whether [receiver] is owned by declaration ([isOwnedReceiverByDeclaration]) at [site], a call or a property access
     * of the graph. A path rooted at a local of inferred uniqueness has the uniqueness that the flow analysis finds
     * after the operands of [site] are evaluated.
     */
    fun declaresOwnedReceiverAt(site: FirElement, receiver: FirExpression): Boolean = context(context) {
        val paths = accessInput(site)?.paths ?: return false
        receiver.isOwnedReceiverByDeclaration { path ->
            if (path.first() in paths.children) paths.uniquenessAlong(path) else Uniqueness.Shared
        }
    }

    /**
     * The state on entry to [element]: the join of the states its first CFG node's predecessors produce.
     */
    fun stateBefore(element: FirElement): UniquenessState =
        statesBefore[element] ?: error("No uniqueness state recorded for ${element.render()}.")

    /**
     * The state on exit from [element]: the state its last CFG node produces.
     */
    fun stateAfter(element: FirElement): UniquenessState =
        statesAfter[element] ?: error("No uniqueness state recorded for ${element.render()}.")

    /**
     * The state inside [call], after the call has taken its arguments: the state its enter node produces. A call with
     * no enter node of its own takes the state before it.
     */
    fun stateInsideCall(call: FirElement): UniquenessState = accesses[call]?.insideCall ?: stateBefore(call)

    fun borrowedSource(symbol: FirBasedSymbol<*>): Path? = context(context) { symbol.borrowedViewSource() }

    fun declaredUniqueness(symbol: FirBasedSymbol<*>): Uniqueness =
        context(context) { symbol.resolveDeclaredUniqueness() }

    /**
     * Whether some root is `Unique` somewhere in the function.
     */
    val ownsAnyPath: Boolean by lazy {
        (statesBefore.values + statesAfter.values).any { state -> state.children.values.any { it.data == Uniqueness.Unique } }
    }

    /**
     * The roots with a path below them that is `Unique`, `Unknown` or `Moved` somewhere in the function. Every path is
     * `Shared` everywhere exactly when this is empty.
     */
    val ownedRoots: Set<FirBasedSymbol<*>> by lazy {
        (statesBefore.values + statesAfter.values).flatMapTo(mutableSetOf()) { state ->
            state.children.filterValues { !it.isSharedThroughout() }.keys
        }
    }

    private fun UniquenessState.isSharedThroughout(): Boolean =
        data == Uniqueness.Shared && children.values.all { it.isSharedThroughout() }

    fun hasState(element: FirElement): Boolean = element in statesBefore

    /** The paths [expression] may denote that the uniqueness state covers: those below a shared `this` start at the property. */
    fun pathsOf(expression: FirExpression): List<Path> =
        context(context) { expression.resolveAccessState().enumeratePaths().toList() }

    /** The paths [expression] may denote, as [OperandTransfer.paths] gives them for an operand. */
    fun denotedPathsOf(expression: FirExpression): List<Path> =
        context(context) { expression.resolveDenotedState().enumeratePaths().toList() }

    /**
     * Whether each value [expression] may produce is read from a path or is no object, as `null` is.
     */
    fun producesOnlyPaths(expression: FirExpression): Boolean = context(context) { expression.producesOnlyPaths() }

    /**
     * Whether [path] is `Unique` on entry to [element].
     */
    fun ownsBefore(element: FirElement, path: Path): Boolean = owns(stateBefore(element), path)

    /**
     * The state at the head of [loop], where the entry and back edges join: before the condition of a `while` loop,
     * before the body of a `do`-`while` loop. The state before [loop] itself is the entry state alone.
     */
    fun stateAtLoopHead(loop: FirLoop): UniquenessState =
        stateBefore(if (loop is FirDoWhileLoop) loop.block else loop.condition)

    /**
     * Whether [path] is `Unique` in [state]. With [rootOwned], the root of [path] counts as `Unique` unless [state] has
     * it `Moved`.
     */
    fun owns(state: UniquenessState, path: Path, rootOwned: Boolean = false): Boolean =
        state.uniquenessOf(path, rootOwned) == Uniqueness.Unique

    /**
     * Whether [state] has an entry for the root [symbol].
     */
    fun hasRoot(state: UniquenessState, symbol: FirBasedSymbol<*>): Boolean = symbol in state.children

    /**
     * The paths below [symbol] that are `Moved` in [state], each given by the symbols after [symbol]. None extends
     * another.
     */
    fun movedBelow(state: UniquenessState, symbol: FirBasedSymbol<*>): List<Path> {
        val moved = state.children[symbol]?.enumerateInconsistentPaths()?.toList() ?: return emptyList()
        return moved.filter { path -> (1 until path.size).none { path.subList(0, it) in moved } }
    }

    /**
     * Whether [path] is `Unique` on exit from [element].
     */
    fun ownsAfter(element: FirElement, path: Path): Boolean = owns(stateAfter(element), path)

    /**
     * The uniqueness of [path]: the join along the path, where a component with no entry has its declared uniqueness.
     * With [rootOwned], the root contributes `Unique` unless it is `Moved`.
     */
    private fun UniquenessState.uniquenessOf(path: Path, rootOwned: Boolean): Uniqueness {
        var node: UniquenessState? = this
        var uniqueness = data
        for ((index, symbol) in path.withIndex()) {
            node = node?.children[symbol]
            val own = node?.data ?: declaredUniqueness(symbol)
            uniqueness = uniqueness.join(if (rootOwned && index == 0 && own != Uniqueness.Moved) Uniqueness.Unique else own)
        }
        return uniqueness
    }

    private fun FirElement.render(): String = "${this::class.simpleName} at ${source?.startOffset}"
}

/**
 * Session component through which the converter reads the uniqueness checker's results.
 */
class UniquenessFacts(session: FirSession) : FirExtensionSessionComponent(session) {
    companion object {
        fun getFactory(): Factory {
            return Factory { session -> UniquenessFacts(session) }
        }
    }

    private val checkerExtensions: List<FirAdditionalCheckersExtension> =
        (uniquenessCheckerFactories + localityCheckerFactories).map { it.create(session) }

    private val cache = session.firCachesFactory.createCache { function: FirFunction, context: CheckerContext ->
        context(context) {
            function.contextWithoutUniquenessDiagnostics()?.let { lexicalContext ->
                context(lexicalContext) { function.buildAnalysis() }
            }
        }
    }

    @OptIn(SymbolInternals::class)
    private val initializationCache = session.firCachesFactory.createCache { key: Pair<FirDeclaration, FirClassSymbol<*>?>, context: CheckerContext ->
        context(context) {
            val (declaration, owner) = key
            val file = when {
                owner == null -> session.firProvider.getFirCallableContainerFile((declaration as FirProperty).symbol)
                owner.classId.isLocal -> context.containingFileSymbol?.fir
                else -> session.firProvider.getFirClassifierContainerFile(owner.classId)
            } ?: error("No containing file for ${owner?.classId ?: declaration.symbol}.")
            val lexicalContext = declaration.contextWithoutUniquenessDiagnostics(file)
            if (lexicalContext == null) null else {
                val graph = declaration.initializationGraph ?: error("Construction initializer has no control-flow graph.")
                context(lexicalContext) { declaration.buildAnalysis(graph) }
            }
        }
    }

    /**
     * The analysis of the initialization code of [declaration], a member of [owner] or, without one, a top-level property;
     * `null` when the uniqueness or locality checkers report an error in it.
     */
    context(context: CheckerContext)
    fun initializationAnalysis(declaration: FirDeclaration, owner: FirClassSymbol<*>?): FunctionUniquenessAnalysis? =
        initializationCache.getValue(declaration to owner, context)

    /**
     * Returns the analysis of [function], or `null` when the uniqueness or locality checkers report an error in it.
     */
    context(context: CheckerContext)
    fun analysis(function: FirFunction): FunctionUniquenessAnalysis? =
        cache.getValue(function, context)

    /**
     * Runs the uniqueness and locality checkers over [this] function, nested declarations included, and returns the
     * checker context at [this] function, or `null` when any of them reports an error. The checkers registered with the
     * session report the same errors to the user; this run only counts them.
     *
     * The run walks down from the containing file so that the checkers see the same containing declarations and
     * elements as in the session's own run.
     */
    @OptIn(SymbolInternals::class)
    context(context: CheckerContext)
    private fun FirFunction.contextWithoutUniquenessDiagnostics(): CheckerContext? {
        val file = moduleData.session.firProvider.getFirCallableContainerFile(symbol)
            ?: context.containingFileSymbol?.fir
            ?: error("No containing file for ${symbol.callableId}.")
        return contextWithoutUniquenessDiagnostics(file)
    }

    context(context: CheckerContext)
    private fun FirDeclaration.contextWithoutUniquenessDiagnostics(file: FirFile): CheckerContext? {
        val reporter = ErrorCountingReporter()
        val components = checkerExtensions.flatMap { extension ->
            listOf(
                DeclarationCheckersDiagnosticComponent(session, reporter, extension.declarationCheckers),
                ExpressionCheckersDiagnosticComponent(session, reporter, extension.expressionCheckers),
                TypeCheckersDiagnosticComponent(session, reporter, extension.typeCheckers),
            )
        }
        val providerContext = context as? CheckerContextForProvider
            ?: error("Expected a ${CheckerContextForProvider::class.simpleName}, got ${context::class.simpleName}.")
        val visitor = TargetCheckerRunningVisitor(
            PersistentCheckerContext(providerContext.sessionHolder, providerContext.returnTypeCalculator),
            components,
            this,
        )
        file.accept(visitor, null)
        val targetContext = visitor.targetContext ?: error("Declaration was not found in ${file.name}.")
        return targetContext.takeUnless { reporter.hasErrors }
    }

    context(context: CheckerContext)
    private fun FirFunction.buildAnalysis(): FunctionUniquenessAnalysis {
        val graph = uniquenessAnalysisGraph
            ?: error("Function ${symbol.callableId} has no control-flow graph of its own.")
        return buildAnalysis(graph)
    }

    context(context: CheckerContext)
    private fun FirDeclaration.buildAnalysis(graph: ControlFlowGraph): FunctionUniquenessAnalysis {
        val flows = graph.resolveUniquenessStateFlows()
        val readOnly = ReadOnlyContext.of(graph, context)

        val nodesByElement = graph.uniquenessAnalysisTargetNodes.groupBy { it.fir }
        val states = EnclosingStateVisitor()
        for ((element, nodes) in nodesByElement) {
            val first = nodes.first()
            states.before[element] = flows.readInputUniquenessStateOf(first) ?: flows.readOutputUniquenessStateOf(first)
            states.after[element] = flows.readOutputUniquenessStateOf(nodes.last())
        }
        val accesses = nodesByElement.accessFacts(flows, readOnly) + (graph.literalConstructorGraphs() + defaultLambdaGraphs()).flatMap { separate ->
            separate.uniquenessAnalysisTargetNodes.groupBy { it.fir }
                .accessFacts(separate.resolveUniquenessStateFlows(), ReadOnlyContext.of(separate, context)).toList()
        }

        acceptChildren(states, states.before[this])
        return FunctionUniquenessAnalysis(context, states.before, states.after, accesses)
    }
}

context(context: CheckerContext)
private fun Map<FirElement, List<CFGNode<*>>>.accessFacts(flows: UniquenessStateFlows, readOnly: ReadOnlyContext): Map<FirElement, AnalysisAccessFacts> =
    mapNotNull { (element, nodes) -> flows.accessFacts(nodes, readOnly)?.let { element to it } }.toMap()

/**
 * The graphs of the constructors of the object literals that the code of [this] graph creates, those created within their
 * superclass arguments included. That code evaluates the superclass arguments of each, and the graph of the constructor holds them.
 */
@OptIn(SymbolInternals::class)
context(context: CheckerContext)
private fun ControlFlowGraph.literalConstructorGraphs(): List<ControlFlowGraph> =
    uniquenessAnalysisTargetNodes.filterIsInstance<AnonymousObjectEnterNode>().toList().flatMap { node ->
        val constructor = node.fir.primaryConstructorIfAny(context.session)?.fir?.controlFlowGraphReference?.controlFlowGraph
        constructor?.let { listOf(it) + it.literalConstructorGraphs() }.orEmpty()
    }

/**
 * The graphs of the lambdas that are default values of parameters of [this] inline function. A call that omits such an argument
 * converts the lambda at the call, and the flow of [this] function does not enter it.
 */
private fun FirDeclaration.defaultLambdaGraphs(): List<ControlFlowGraph> =
    (this as? FirFunction)?.takeIf { it.isInline }?.valueParameters.orEmpty().mapNotNull { parameter ->
        (parameter.defaultValue as? FirAnonymousFunctionExpression)?.anonymousFunction?.controlFlowGraphReference?.controlFlowGraph
    }

internal data class AnalysisAccessFacts(
    val insideCall: UniquenessState?,
    val input: UniquenessFlowFacts?,
    val transfer: CallTransfer?,
)

context(context: CheckerContext)
private fun UniquenessStateFlows.accessFacts(nodes: List<CFGNode<*>>, readOnly: ReadOnlyContext): AnalysisAccessFacts? {
    var insideCall: UniquenessState? = null
    var input: UniquenessFlowFacts? = null
    var transfer: CallTransfer? = null
    for (node in nodes) {
        transfer = transferAt(node, readOnly) ?: transfer
        if (node is FunctionCallEnterNode && node.firAsFunctionCallOrNull != null) insideCall = readOutputUniquenessStateOf(node)
        else if (node !is QualifiedAccessNode) continue
        input = readInputFactsOf(node) ?: input
    }
    if (listOfNotNull(insideCall, input, transfer).isEmpty()) return null
    return AnalysisAccessFacts(insideCall, input, transfer)
}

/** The choice of a model that the analysis made at [node], which enters a call or reads a property. */
private fun UniquenessStateFlows.modelAt(node: CFGNode<*>): ModelAccessFact? {
    val facts = this[node].joinFactsOverEdgeKinds() ?: return null
    return when (node) {
        is FunctionCallEnterNode -> facts.callEntries[node.firAsFunctionCallOrNull]?.model
        is QualifiedAccessNode -> facts.accesses[node.fir]
        else -> null
    }
}

/** What the call, property access or store that [node] enters or makes does with its operands, or `null` for any other node. */
context(context: CheckerContext)
internal fun UniquenessStateFlows.transferAt(node: CFGNode<*>, readOnly: ReadOnlyContext): CallTransfer? {
    val before = readInputFactsOf(node) ?: UniquenessFlowFacts(readOutputUniquenessStateOf(node))
    return when (node) {
        is FunctionCallEnterNode -> node.firAsFunctionCallOrNull?.operandModes(readOnly, modelAt(node))?.toTransfer(before.paths)
        is DelegatedConstructorCallNode -> node.fir.operandModes(readOnly).toTransfer(before.paths)
        is QualifiedAccessNode -> node.fir.accessorModes(readOnly, modelAt(node)).toTransfer(before.paths)
        is EqualityOperatorCallNode -> node.fir.implicitOperandModes(readOnly).toTransfer(before.paths)
        is StringConcatenationCallNode -> node.fir.implicitOperandModes(readOnly).toTransfer(before.paths)
        is VariableAssignmentNode -> node.fir.storeModes(readOnly, before).toTransfer(before.paths)
        else -> null
    }
}

private class EnclosingStateVisitor : FirVisitor<Unit, UniquenessState?>() {
    val before = mutableMapOf<FirElement, UniquenessState>()
    val after = mutableMapOf<FirElement, UniquenessState>()

    override fun visitElement(element: FirElement, data: UniquenessState?) {
        val own = before[element]
        if (own != null) {
            element.acceptChildren(this, own)
        } else {
            val inherited = data ?: error("No enclosing uniqueness state for ${element::class.simpleName}.")
            before[element] = inherited
            after[element] = inherited
            element.acceptChildren(this, inherited)
        }
    }
}

/** Counts reported errors immediately for analysis eligibility, without retaining diagnostics for commitment. */
private class ErrorCountingReporter : PendingDiagnosticReporter() {
    private var errorCount: Int = 0
    override val hasErrors: Boolean get() = errorCount != 0
    override val hasWarningsForWError: Boolean get() = false

    override fun checkAndCommitReportsOn(element: AbstractKtSourceElement, context: DiagnosticContext, commitEverything: Boolean) = Unit

    override fun report(diagnostic: KtDiagnostic?, context: DiagnosticContext) {
        if (diagnostic?.severity == Severity.ERROR) errorCount++
    }
}

/**
 * Runs [components] on [target] and everything nested in it, visiting only the declarations that enclose [target]
 * on the way down.
 */
private class TargetCheckerRunningVisitor(
    context: CheckerContextForProvider,
    private val components: List<AbstractDiagnosticCollectorComponent>,
    private val target: FirDeclaration,
) : AbstractDiagnosticCollectorVisitor(context) {
    private var insideTarget = false

    var targetContext: CheckerContext? = null
        private set

    override fun shouldVisitDeclaration(declaration: FirDeclaration): Boolean =
        insideTarget || declaration is FirFile || declaration === target || declaration.encloses(target)

    override fun checkElement(element: FirElement) {
        if (element === target) {
            insideTarget = true
            targetContext = context
        }
        if (!insideTarget) return
        for (component in components) {
            element.accept(component, context)
        }
    }

    override fun onDeclarationExit(declaration: FirDeclaration) {
        if (declaration === target) insideTarget = false
    }

    override fun visitField(field: FirField, data: Nothing?) {
        super.visitField(field, data)
        onDeclarationExit(field)
    }

    private fun FirDeclaration.encloses(other: FirDeclaration): Boolean {
        val outer = source ?: return false
        val inner = other.source ?: return false
        return outer.startOffset <= inner.startOffset && inner.endOffset <= outer.endOffset
    }
}

val FirSession.uniquenessFacts: UniquenessFacts by FirSession.sessionComponentAccessor()
