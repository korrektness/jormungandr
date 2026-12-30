package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.KtFakeSourceElementKind
import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.formver.common.*
import org.jetbrains.kotlin.formver.facts.GraphStep
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.ControlFlowGraph
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirBasicDeclarationChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirFunctionChecker
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirReturnExpression
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.JumpNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.ThrowExceptionNode
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.uniqueness.plugin.UniquenessErrors.ESCAPE_UNIQUENESS_INCONSISTENCY
import org.jetbrains.kotlin.formver.uniqueness.plugin.UniquenessErrors.CONTEXT_ESCAPE_UNIQUENESS_INCONSISTENCY

/**
 * The expressions whose objects leave the state of the current function at [node]: the value of a `return` or a `throw`, and
 * each operand that the [CallTransfer] of the node lets its call or store write, keep or own. A value that a store gives to an
 * owned path without calling a setter stays in that state.
 */
context(context: CheckerContext)
private fun UniquenessStateFlows.escapesAt(step: GraphStep): Collection<FirExpression> {
    val node = step.node
    if (node is ThrowExceptionNode) return listOf(node.fir.exception)
    if (node is JumpNode) return listOfNotNull((node.fir as? FirReturnExpression)?.result)
    val transfer = transferAt(step) ?: return emptyList()
    val stored = operandDecisions.getValue(step).stored ?: return transfer.taken
    return transfer.taken.filter { it != stored }
}

context(context: CheckerContext, reporter: DiagnosticReporter)
private fun reportEscapeUniquenessInconsistency(
    ownerElement: FirElement,
    escapingExpression: FirExpression,
    inconsistentPath: Path,
    related: List<RelatedLocation>,
) {
    if (escapingExpression.source?.kind is KtFakeSourceElementKind.ImplicitContextParameterArgument) {
        reporter.reportFailure(Failure(
            CONTEXT_ESCAPE_UNIQUENESS_INCONSISTENCY, ownerElement.source,
            AttributeCondition.Path(inconsistentPath, contextType = escapingExpression.resolvedType),
            related = related,
        ))
    } else {
        reporter.reportAttributeFailure(
            escapingExpression.source ?: ownerElement.source,
            ESCAPE_UNIQUENESS_INCONSISTENCY,
            inconsistentPath,
            related = related,
        )
    }
}

/**
 * Checks that escaping references do not contain moved paths.
 *
 * An escaping reference can be defined as a reference leaving the scope of the current function. If a subpath of such
 * reference is moved this represents an inconsistency.
 *
 * TODO: Do not consider locally caught `throw`s as escape operations.
 */
internal object FunctionEscapeUniquenessConsistencyChecker : FirFunctionChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirFunction) {
        declaration.uniquenessAnalysisGraph?.let { checkEscapes(it) }
    }
}

/** [FunctionEscapeUniquenessConsistencyChecker] for the initializer of a member property, a superinterface delegate and an `init` block. */
internal object InitializerEscapeUniquenessConsistencyChecker : FirBasicDeclarationChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirDeclaration) {
        declaration.memberInitializationGraph?.let { checkEscapes(it) }
    }
}

context(context: CheckerContext, reporter: DiagnosticReporter)
private fun checkEscapes(graph: ControlFlowGraph) {
    val uniquenessStateFlows = graph.resolveUniquenessStateFlows()
    val moveSites by lazy { graph.resolveMoveSites(uniquenessStateFlows) }

    for (step in graph.uniquenessAnalysisSteps) {
        if (step.node.isDead) continue

        val inputUniquenessState = lazy {
            uniquenessStateFlows.readInputUniquenessStateOf(step) ?: EmptyUniquenessState
        }

        for (escapingExpression in uniquenessStateFlows.escapesAt(step)) {
            val escapeAccessState = escapingExpression.resolveAccessState()

            for (accessPath in escapeAccessState.enumeratePaths()) {
                val uniquenessSubstate = inputUniquenessState.value.find(accessPath) ?: continue

                for (movedPath in uniquenessSubstate.enumerateInconsistentPaths()) {
                    val path = accessPath + movedPath
                    reportEscapeUniquenessInconsistency(
                        step.fir,
                        escapingExpression,
                        path,
                        moveLocations(moveSites.readInputMoveSitesOf(step, path).mapNotNull { it.fir.source }),
                    )
                }
            }
        }
    }
}
