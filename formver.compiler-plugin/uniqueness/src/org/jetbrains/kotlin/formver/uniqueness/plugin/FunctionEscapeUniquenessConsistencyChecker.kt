package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.KtFakeSourceElementKind
import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.formver.locality.plugin.lentReceivers
import org.jetbrains.kotlin.formver.common.*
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
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.allReceiverExpressions
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.CFGNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.DelegatedConstructorCallNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.FunctionCallEnterNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.JumpNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.QualifiedAccessNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.VariableAssignmentNode
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.ThrowExceptionNode
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.uniqueness.plugin.UniquenessErrors.ESCAPE_UNIQUENESS_INCONSISTENCY
import org.jetbrains.kotlin.formver.uniqueness.plugin.UniquenessErrors.CONTEXT_ESCAPE_UNIQUENESS_INCONSISTENCY

/**
 * Resolves expressions that leave the current function state through this CFG node.
 */
context(context: CheckerContext)
fun CFGNode<*>.resolveEscapes(): Sequence<FirExpression> =
    when (this) {
        is ThrowExceptionNode -> sequenceOf(fir.exception)

        is JumpNode -> {
            val result = (fir as? FirReturnExpression)?.result ?: return emptySequence()
            sequenceOf(result)
        }

        is FunctionCallEnterNode -> {
            val call = firAsFunctionCallOrNull ?: return emptySequence()
            call.lentReceivers(context.session).asSequence() + call.arguments
        }

        is DelegatedConstructorCallNode -> fir.arguments.asSequence()

        is QualifiedAccessNode -> fir.accessorEscapes()
        is VariableAssignmentNode -> (fir.lValue as? FirQualifiedAccessExpression)?.accessorEscapes() ?: emptySequence()

        else -> emptySequence()
    }

context(context: CheckerContext)
private fun FirQualifiedAccessExpression.accessorEscapes(): Sequence<FirExpression> =
    if (accessorCallProperty(context.session) != null) allReceiverExpressions.asSequence() else emptySequence()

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
object FunctionEscapeUniquenessConsistencyChecker : FirFunctionChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirFunction) {
        declaration.uniquenessAnalysisGraph?.let { checkEscapes(it) }
    }
}

/** [FunctionEscapeUniquenessConsistencyChecker] for the initializer of a member property, a superinterface delegate and an `init` block. */
object InitializerEscapeUniquenessConsistencyChecker : FirBasicDeclarationChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirDeclaration) {
        declaration.memberInitializationGraph?.let { checkEscapes(it) }
    }
}

context(context: CheckerContext, reporter: DiagnosticReporter)
private fun checkEscapes(graph: ControlFlowGraph) {
    val uniquenessStateFlows = graph.resolveUniquenessStateFlows()
    val moveSites by lazy { graph.resolveMoveSites(uniquenessStateFlows) }

    for (node in graph.uniquenessAnalysisTargetNodes) {
        if (node.isDead) continue

        val inputUniquenessState = lazy {
            uniquenessStateFlows.readInputUniquenessStateOf(node) ?: EmptyUniquenessState
        }

        for (escapingExpression in node.resolveEscapes()) {
            val escapeAccessState = escapingExpression.resolveAccessState()

            for (accessPath in escapeAccessState.enumeratePaths()) {
                val uniquenessSubstate = inputUniquenessState.value.find(accessPath) ?: continue

                for (movedPath in uniquenessSubstate.enumerateInconsistentPaths()) {
                    val path = accessPath + movedPath
                    reportEscapeUniquenessInconsistency(
                        node.fir,
                        escapingExpression,
                        path,
                        moveLocations(moveSites.readInputMoveSitesOf(node, path).mapNotNull { it.fir.source }),
                    )
                }
            }
        }
    }
}
