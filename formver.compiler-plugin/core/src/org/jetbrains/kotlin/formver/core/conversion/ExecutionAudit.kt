package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirAnonymousObject
import org.jetbrains.kotlin.fir.declarations.FirClass
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.expressions.FirAnnotation
import org.jetbrains.kotlin.fir.expressions.FirAnonymousFunctionExpression
import org.jetbrains.kotlin.fir.expressions.FirCall
import org.jetbrains.kotlin.fir.expressions.FirDelegatedConstructorCall
import org.jetbrains.kotlin.fir.expressions.FirEqualityOperatorCall
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirLiteralExpression
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirStringConcatenationCall
import org.jetbrains.kotlin.fir.expressions.FirVarargArgumentsExpression
import org.jetbrains.kotlin.fir.expressions.FirVariableAssignment
import org.jetbrains.kotlin.fir.expressions.unwrapArgument
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.core.boundDispatchReceiver
import org.jetbrains.kotlin.formver.core.functionCallArguments
import org.jetbrains.kotlin.formver.locality.plugin.NodeKind
import org.jetbrains.kotlin.formver.locality.plugin.nodeKind
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Accounts for the executable nodes of each FIR body, and for the operands of its calls, before its program is verified.
 * A node whose [nodeKind] is [NodeKind.UNKNOWN] is rejected.
 *
 * Each operand of a call, a property access, an assignment, `==` or a string template is either evaluated by an operand
 * binder such as [evaluateOperands], or belongs to a call that is exempt because its conversion evaluates operands in its own way.
 */
class ExecutionAudit {
    private class Frame {
        val consumed = identitySet()
        val evaluated = identitySet()
        val exempt = identitySet()
    }

    private var active: Frame? = null
    private var initialized: MutableSet<FirElement>? = null
    private var failure: SnaktInternalException? = null

    fun consume(element: FirElement?) {
        if (element != null) active?.consumed?.add(element)
    }

    /** Records that an operand binder evaluated [operand], or that its call reads no value of it when it runs. */
    fun evaluate(operand: FirExpression?) {
        if (operand != null) active?.evaluated?.add(operand.unwrapArgument())
    }

    /** Records that the code that converts [call], a node with operands, evaluates some of them without an operand binder. */
    fun exempt(call: FirElement?) {
        if (call != null) active?.exempt?.add(call)
    }

    fun <T> body(owner: FirBasedSymbol<*>, root: FirElement, convert: () -> T): T {
        initialized?.add(root)
        val parent = active
        val frame = Frame()
        active = frame
        try {
            return convert().also {
                if (failure == null) failure = check(owner, root, frame)
            }
        } finally { active = parent }
    }

    /** Runs [convert] for the initialization of [owner], which must pass each element of [code] to [body]. */
    fun initialization(owner: FirBasedSymbol<*>, code: List<FirElement>, convert: () -> Unit) {
        val enclosing = initialized
        val converted = identitySet()
        initialized = converted
        try {
            convert()
        } finally { initialized = enclosing }
        val omitted = code.firstOrNull { it !in converted } ?: return
        if (failure == null) failure = failure(owner, omitted, omitted, "omitted")
    }

    private fun failure(owner: FirBasedSymbol<*>, root: FirElement, node: FirElement, problem: String) =
        SnaktInternalException(node.source ?: root.source,
            "Conversion of $owner $problem ${node.javaClass.simpleName} at offset ${node.source?.startOffset}")

    private fun check(owner: FirBasedSymbol<*>, root: FirElement, frame: Frame): SnaktInternalException? {
        fun failure(node: FirElement, problem: String) = failure(owner, root, node, problem)
        val walk = ExpectedExecution(frame.consumed)
        root.accept(walk)
        walk.unknown?.let { return failure(it, "met an unknown") }
        walk.missing?.let { return failure(it, "omitted") }
        for ((call, operands) in walk.operands) {
            val unevaluated = operands.firstOrNull { it !in frame.evaluated }
            if (call in frame.exempt) {
                if (unevaluated == null) return failure(call, "exempted, though an operand binder evaluated each operand of it,")
            } else if (unevaluated != null) return failure(unevaluated, "evaluated without an operand binder")
        }
        return null
    }

    /**
     * Throws if an initialization omitted some of its code, or if a body converted so far held an unknown node, left an executable
     * node unconsumed, evaluated an operand outside an operand binder without an exemption, or exempted a call although a binder
     * evaluated each of its operands.
     */
    fun check() { failure?.let { throw it } }
}

private fun identitySet(): MutableSet<FirElement> = Collections.newSetFromMap(IdentityHashMap())

private fun FirPropertyAccessExpression.receiversAndContextArguments(): List<FirExpression> =
    listOfNotNull(boundDispatchReceiver, extensionReceiver) + contextArguments

/** The operands of [this] call or access, apart from literals of values and functions. */
private fun FirElement.auditedOperands(): List<FirExpression> = when (this) {
    is FirFunctionCall -> functionCallArguments
    is FirPropertyAccessExpression -> receiversAndContextArguments()
    is FirVariableAssignment -> (lValue as? FirPropertyAccessExpression)?.receiversAndContextArguments().orEmpty() + rValue
    is FirDelegatedConstructorCall -> contextArguments + argumentList.arguments
    is FirEqualityOperatorCall, is FirStringConcatenationCall -> (this as FirCall).argumentList.arguments
    else -> emptyList()
}.flatMap { if (it is FirVarargArgumentsExpression) it.arguments else listOf(it) }
    .map { it.unwrapArgument() }
    .filter { it !is FirLiteralExpression && it !is FirAnonymousFunctionExpression }

private class ExpectedExecution(private val consumed: Set<FirElement>) : FirVisitorVoid() {
    private val seen = identitySet()
    private val delegated = identitySet()
    private val assigned = identitySet()
    val operands = mutableListOf<Pair<FirElement, List<FirExpression>>>()
    var missing: FirElement? = null
        private set
    var unknown: FirElement? = null
        private set

    @OptIn(DirectDeclarationsAccess::class)
    override fun visitElement(element: FirElement) {
        if (missing != null || unknown != null || !seen.add(element)) return
        if (element is FirAnonymousObject) {
            for (declaration in element.declarations) {
                if (declaration is FirConstructor) declaration.delegatedConstructor?.accept(this)
            }
            return
        }
        if (element is FirFunction || element is FirClass || element is FirAnnotation) return
        val kind = element.nodeKind
        if (kind == NodeKind.UNKNOWN) {
            unknown = element
            return
        }
        if (element is FirDelegatedConstructorCall) {
            delegated += element.contextArguments
            delegated += element.argumentList.arguments
        } else if (element !in consumed && (kind != NodeKind.INERT || element in delegated)) {
            missing = element
            return
        }
        if (element is FirVariableAssignment) assigned += element.lValue
        val ownOperands = if (element in assigned) emptyList() else element.auditedOperands()
        if (ownOperands.isNotEmpty()) operands += element to ownOperands
        element.acceptChildren(this)
    }
}
