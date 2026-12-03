/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.resolve.dfa.PersistentFlow
import org.jetbrains.kotlin.fir.resolve.dfa.RealVariable
import org.jetbrains.kotlin.fir.resolve.dfa.controlFlowGraph
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.canBeNull
import org.jetbrains.kotlin.fir.types.isAnyOrNullableAny
import org.jetbrains.kotlin.fir.types.typeContext
import org.jetbrains.kotlin.fir.types.withNullability
import org.jetbrains.kotlin.fir.unwrapUseSiteSubstitutionOverrides
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.common.erasedCastTarget
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.InhaleDirect
import org.jetbrains.kotlin.formver.core.embeddings.expression.Is
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.withNewTypeInvariants
import org.jetbrains.kotlin.types.SmartcastStability

/**
 * Assumes the types that Kotlin's data-flow analysis gives [captures] and the member paths below them on entry to
 * [this] lambda or anonymous object method, erased as a cast checks them. Only a value that cannot change has any: what
 * Kotlin knows of it at the creation holds at every later run. A path is a chain of member `val`s with default getters
 * that [this] reads.
 */
context(converter: ProgramConversionContext)
internal fun FirFunction.captureTypesOnEntry(captures: Map<FirBasedSymbol<*>, VariableEmbedding>): List<ExpEmbedding> {
    val flow = controlFlowGraphReference?.controlFlowGraph?.enterNode?.flow
        ?: throw SnaktInternalException(source, "A function that captures ${captures.keys} has no control-flow graph")
    val roots = captures.entries.map { (symbol, variable) ->
        val root = if (symbol is FirVariableSymbol<*>) RealVariable(symbol, false, null, null, symbol.resolvedReturnType)
            else RealVariable.implicit(symbol, symbol.declaredReceiverType())
        root to variable
    }.filter { (root, _) -> flow.isStable(root) }
    val read = MemberReads().also { accept(it) }.properties
    val paths = flow.knownVariables.filterIsInstance<RealVariable>()
        .filter { it.dispatchReceiver != null && it.memberProperty() in read && flow.isStable(it) }
        .sortedBy { it.depth() }
    return buildList {
        fun assume(value: ExpEmbedding, variable: RealVariable) {
            for (type in flow.typesOf(variable)) add(InhaleDirect(Is(value, converter.embedType(type))))
        }
        for ((root, capture) in roots) assume(capture, root)
        for (path in paths) for ((root, capture) in roots) {
            assume(path.valueBelow(flow.unwrapVariable(root), capture) ?: continue, path)
        }
    }
}

context(converter: ProgramConversionContext)
private fun PersistentFlow.isStable(variable: RealVariable): Boolean =
    variable.getStability(this, converter.session) == SmartcastStability.STABLE_VALUE

context(converter: ProgramConversionContext)
private fun PersistentFlow.typesOf(variable: RealVariable): List<ConeKotlinType> {
    val session = converter.session
    val known = getTypeStatement(unwrapVariable(variable))?.upperTypes.orEmpty()
    val nonNull = variable.originalType.takeIf { it.canBeNull(session) && known.any { type -> !type.canBeNull(session) } }
        ?.withNullability(false, session.typeContext)
    return (known.filterNot { it.isAnyOrNullableAny } + listOfNotNull(nonNull)).map { it.erasedCastTarget(session) }.distinct()
}

private fun RealVariable.depth(): Int = dispatchReceiver?.let { it.depth() + 1 } ?: 0

/** The member property that [this] path reads last, or `null` when it is not the member of a class alone. */
private fun RealVariable.memberProperty(): FirPropertySymbol? =
    (symbol as? FirPropertySymbol)?.takeIf { extensionReceiver == null }?.unwrapUseSiteSubstitutionOverrides()

/** The value of [this] path when it starts at [root], whose value is [rootValue]. */
context(converter: ProgramConversionContext)
private fun RealVariable.valueBelow(root: RealVariable, rootValue: ExpEmbedding): ExpEmbedding? {
    if (this == root) return rootValue
    val receiver = dispatchReceiver ?: return null
    val receiverValue = receiver.valueBelow(root, rootValue) ?: return null
    val symbol = memberProperty() ?: return null
    val property = converter.embedProperty(symbol.findFinalParentProperty() ?: symbol)
    if (!property.hasDefaultBehaviour || !property.isVal) return null
    val type = converter.embedType(receiver.originalType.erasedCastTarget(converter.session))
    val typedReceiver = if (receiver == root) receiverValue else receiverValue.withNewTypeInvariants(type, converter.typeResolver) { proven = true }
    return property.getter?.getValue(typedReceiver, converter.typeResolver)
}

private class MemberReads : FirVisitorVoid() {
    val properties = mutableSetOf<FirPropertySymbol>()

    override fun visitElement(element: FirElement) {
        if (element is FirQualifiedAccessExpression) {
            (element.calleeReference.symbol as? FirPropertySymbol)?.let { properties += it.unwrapUseSiteSubstitutionOverrides() }
        }
        element.acceptChildren(this)
    }
}
