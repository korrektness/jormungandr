/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.resolve.dfa.RealVariable
import org.jetbrains.kotlin.fir.resolve.dfa.controlFlowGraph
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.canBeNull
import org.jetbrains.kotlin.fir.types.isAnyOrNullableAny
import org.jetbrains.kotlin.fir.types.typeContext
import org.jetbrains.kotlin.fir.types.withNullability
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.common.erasedCastTarget
import org.jetbrains.kotlin.types.SmartcastStability

/**
 * The types, besides [declaredType], that Kotlin's data-flow analysis gives the captured [symbol] on entry to [this]
 * lambda or anonymous object method, erased as a cast checks them. Only a capture whose value cannot change, such as a
 * parameter, a non-delegated local `val` or a receiver, has any: what Kotlin knows of it at the creation holds at every
 * later run.
 */
context(converter: ProgramConversionContext)
internal fun FirFunction.captureTypesOnEntry(symbol: FirBasedSymbol<*>, declaredType: ConeKotlinType): List<ConeKotlinType> {
    val session = converter.session
    val graph = controlFlowGraphReference?.controlFlowGraph
        ?: throw SnaktInternalException(source, "A function that captures $symbol has no control-flow graph")
    val flow = graph.enterNode.flow
    val variable = if (symbol is FirVariableSymbol<*>) RealVariable(symbol, false, null, null, declaredType)
        else RealVariable.implicit(symbol, declaredType)
    if (variable.getStability(flow, session) != SmartcastStability.STABLE_VALUE) return emptyList()
    val known = flow.getTypeStatement(flow.unwrapVariable(variable))?.upperTypes.orEmpty()
    val nonNull = declaredType.takeIf { it.canBeNull(session) && known.any { type -> !type.canBeNull(session) } }
        ?.withNullability(false, session.typeContext)
    return (known.filterNot { it.isAnyOrNullableAny } + listOfNotNull(nonNull)).map { it.erasedCastTarget(session) }.distinct()
}
