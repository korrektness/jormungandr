/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.expressions.FirCall
import org.jetbrains.kotlin.fir.expressions.FirContextArgumentListOwner
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.resolve.ScopeSession
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.scopes.overriddenFunctions
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirReceiverParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.unwrapSubstitutionOverrides
import org.jetbrains.kotlin.formver.core.boundDispatchReceiver
import org.jetbrains.kotlin.formver.core.embeddings.callables.FunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.parameterVariables
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.parameterArguments
import org.jetbrains.kotlin.formver.core.signatureParameterSymbols

/** The keys that bind the receivers, context parameters and value parameters of this declaration, in signature order. */
internal fun FirFunctionSymbol<*>.formalSlots(
    dispatch: Boolean = receiverType != null, extension: FirReceiverParameterSymbol? = extensionReceiverSymbol,
): List<SubstitutedArgument> = buildList {
    if (dispatch) add(SubstitutedArgument.DispatchThis)
    extension?.let { add(SubstitutedArgument.ExtensionThis(it)) }
    signatureParameterSymbols.mapTo(this) { SubstitutedArgument.ValueParameter(it) }
}

internal fun FunctionSignature.constructorBindings(constructor: FirConstructorSymbol): Map<SubstitutedArgument, ExpEmbedding> =
    parameterVariables(constructor).associate { (parameter, value) -> SubstitutedArgument.ValueParameter(parameter) to value }

/** Values bound to these slots, under the corresponding names of [declaration]. Unfilled slots stay unbound. */
internal fun <T : Any> List<SubstitutedArgument>.rebind(
    values: Map<SubstitutedArgument, T>, declaration: FirFunctionSymbol<*>,
): Map<SubstitutedArgument, T> {
    val target = declaration.formalSlots()
    check(size == target.size) { "Binding $size slots to ${target.size} parameters of ${declaration.callableId}" }
    return buildMap {
        this@rebind.forEachIndexed { index, slot -> values[slot]?.let { put(target[index], it) } }
    }
}

/**
 * [written] lists the operands in evaluation order and [parameters] leaves off the receivers. [formal] includes every
 * slot, [sources] gives its written operand or null, and [omitted] lists the parameters Kotlin fills after [written].
 */
internal class CallSlots(
    val callee: FirFunctionSymbol<*>,
    dispatch: FirExpression?,
    extension: FirExpression?,
    arguments: List<Pair<FirValueParameterSymbol, FirExpression>>,
) {
    val formal = callee.formalSlots(
        dispatch = dispatch != null,
        extension = extension?.let { checkNotNull(callee.unwrapSubstitutionOverrides().extensionReceiverSymbol) },
    )
    val parameters = arguments.map { (symbol, value) -> SubstitutedArgument.ValueParameter(symbol) to value }
    val written = buildList<Pair<SubstitutedArgument, FirExpression>> {
        for (slot in formal) when (slot) {
            SubstitutedArgument.DispatchThis -> add(slot to checkNotNull(dispatch))
            is SubstitutedArgument.ExtensionThis -> add(slot to checkNotNull(extension))
            is SubstitutedArgument.ValueParameter -> break
        }
        addAll(parameters)
    }
    val sources: List<FirExpression?> get() = inFormalOrder { written[it].second }
    val hasOmissions: Boolean get() = written.size < formal.size
    val omitted: List<IndexedValue<SubstitutedArgument.ValueParameter>> get() {
        if (!hasOmissions) return emptyList()
        val given = parameters.mapTo(mutableSetOf()) { it.first }
        return formal.filterIsInstance<SubstitutedArgument.ValueParameter>().withIndex().filter { it.value !in given }
    }

    /** The [value] at each written index, projected into formal order with nulls for omissions. */
    fun <T> inFormalOrder(value: (Int) -> T): List<T?> {
        val bySlot = written.indices.associate { written[it].first to value(it) }
        return formal.map { bySlot[it] }
    }

    fun isInFormalOrder(allowMissingTail: Boolean): Boolean =
        (allowMissingTail || !hasOmissions) && written.indices.all { written[it].first == formal[it] }

    fun omittedArguments(session: FirSession, scopeSession: ScopeSession) = omitted.map { (index, slot) ->
        OmittedArgument(slot, callee.defaultArgument(index, session, scopeSession))
    }
}

/** A delegation's slots exclude the constructed receiver, which construction supplies separately. */
internal fun <T> T.callSlots(symbol: FirFunctionSymbol<*>): CallSlots where T : FirCall, T : FirContextArgumentListOwner {
    val call = this as? FirFunctionCall
    return CallSlots(symbol, call?.boundDispatchReceiver, call?.extensionReceiver, parameterArguments(symbol))
}

internal data class DefaultArgument(val declaration: FirFunctionSymbol<*>, val expression: FirExpression)

internal data class OmittedArgument(val slot: SubstitutedArgument.ValueParameter, val default: DefaultArgument?) {
    val isEmptyVararg: Boolean get() = default == null && slot.symbol.isVararg
}

internal val FirFunctionSymbol<*>.defaultSource: FirFunctionSymbol<*>
    get() = unwrapSubstitutionOverrides().takeIf { it.isGeneratedCopy } ?: this

/** The default Kotlin runs at signature position [index], with the declaration whose parameters its expression reads. */
@OptIn(SymbolInternals::class)
internal fun FirFunctionSymbol<*>.defaultArgument(index: Int, session: FirSession, scopeSession: ScopeSession): DefaultArgument? {
    val source = defaultSource
    source.signatureParameterSymbols[index].fir.defaultValue?.let { return DefaultArgument(source, it) }
    val declaration = unwrapSubstitutionOverrides().defaultDeclaration(index, session, scopeSession) ?: return null
    val value = declaration.signatureParameterSymbols[index].fir.defaultValue ?: return null
    return DefaultArgument(declaration, value)
}

private fun FirFunctionSymbol<*>.defaultDeclaration(index: Int, session: FirSession, scopeSession: ScopeSession): FirFunctionSymbol<*>? {
    if (signatureParameterSymbols[index].hasDefaultValue) return this
    if (this !is FirNamedFunctionSymbol) return null
    val owner = getContainingClassSymbol() as? FirClassSymbol<*> ?: return null
    return overriddenFunctions(owner, session, scopeSession)
        .firstNotNullOfOrNull { it.unwrapFakeOverrides().defaultDeclaration(index, session, scopeSession) }
}
