package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirAnonymousObject
import org.jetbrains.kotlin.fir.declarations.FirClass
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.expressions.FirAnnotation
import org.jetbrains.kotlin.fir.expressions.FirCall
import org.jetbrains.kotlin.fir.expressions.FirDelegatedConstructorCall
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirThrowExpression
import org.jetbrains.kotlin.fir.expressions.FirVariableAssignment
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import java.util.Collections
import java.util.IdentityHashMap

/** Accounts for the executable nodes of each FIR body before its program is verified. */
class ExecutionAudit {
    private var active: MutableSet<FirElement>? = null
    private var missing: SnaktInternalException? = null

    fun consume(element: FirElement?) {
        if (element != null) active?.add(element)
    }

    fun <T> body(owner: FirBasedSymbol<*>, root: FirElement, convert: () -> T): T {
        val parent = active
        val consumed = identitySet()
        active = consumed
        try {
            return convert().also {
                if (missing == null) {
                    val walk = ExpectedExecution(consumed)
                    root.accept(walk)
                    val node = walk.missing
                    if (node != null) missing = SnaktInternalException(node.source ?: root.source,
                        "Conversion of $owner omitted ${node.javaClass.simpleName} at offset ${node.source?.startOffset}")
                }
            }
        } finally { active = parent }
    }

    /** Throws if a body converted so far left an executable node unconsumed. */
    fun check() { missing?.let { throw it } }
}

private fun identitySet(): MutableSet<FirElement> = Collections.newSetFromMap(IdentityHashMap())

private fun FirElement.hasEffect(): Boolean = when (this) {
    is FirCall, is FirPropertyAccessExpression, is FirVariableAssignment, is FirThrowExpression -> true
    else -> false
}

private class ExpectedExecution(private val consumed: Set<FirElement>) : FirVisitorVoid() {
    private val seen = identitySet()
    private val delegated = identitySet()
    var missing: FirElement? = null
        private set

    @OptIn(DirectDeclarationsAccess::class)
    override fun visitElement(element: FirElement) {
        if (missing != null || !seen.add(element)) return
        if (element is FirAnonymousObject) {
            for (declaration in element.declarations) {
                if (declaration is FirConstructor) declaration.delegatedConstructor?.accept(this)
            }
            return
        }
        if (element is FirFunction || element is FirClass || element is FirAnnotation) return
        if (element is FirDelegatedConstructorCall) {
            delegated += element.contextArguments
            delegated += element.argumentList.arguments
        } else if (element !in consumed && (element.hasEffect() || element in delegated)) {
            missing = element
            return
        }
        element.acceptChildren(this)
    }
}
