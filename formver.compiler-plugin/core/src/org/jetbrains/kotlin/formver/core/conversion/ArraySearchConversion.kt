/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.resolve.fullyExpandedType
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.types.*
import org.jetbrains.kotlin.formver.common.externalSpecificationSymbol
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.GenericArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.embeddings.types.nullableAny
import org.jetbrains.kotlin.formver.intrinsics.plugin.ArraySearchKind
import org.jetbrains.kotlin.formver.intrinsics.plugin.arraySearch

/**
 * Converts [call] when it is a `contains` or `indexOf` of an array without an external model; `null` for any other call. The library compares the
 * searched value with the elements in order by its `equals`. A value whose static type does not have known equality gives
 * an opaque search, whose index in an `Array<T>` is still -1 or a valid one unless an operand awaits a platform null
 * check; see [hasKnownEquality].
 */
internal fun StmtConversionContext.convertArraySearch(call: FirFunctionCall, symbol: FirFunctionSymbol<*>): ExpEmbedding? {
    val search = symbol.arraySearch() ?: return null
    if (symbol.externalSpecificationSymbol(session) != symbol) return null
    val receiver = call.extensionReceiver ?: return null
    val query = call.arguments.single()
    val operandList = listOf(operandOf(call, receiver), operandOf(call, query))
    val operands = evaluateOperands(operandList)
    val elementType = arrayElementType(receiver.resolvedType)
    if (elementType == null || !hasKnownEquality(query.resolvedType)) {
        val indexesGenericArray = search == ArraySearchKind.IndexOf &&
                symbol.resolvedReceiverType?.classId == GenericArrayEmbedding.classId &&
                operandList.all { it.deferredCheck == null }
        return unknownEqualitySearch(
            call, symbol, operands.declarations + operands.values, embedType(call.resolvedType),
            operands.values.first().takeIf { indexesGenericArray },
        )
    }
    registerFixedEquality(query.resolvedType)
    trust.recordArraySearch(symbol)
    val arrayClass = PrimitiveArrayEmbedding.of(symbol.resolvedReceiverType?.classId)
    return operands.around { (array, element) ->
        val index = ArrayIndexOf(array, element, arrayClass, elementType, ownsBefore(call, receiver))
        when (search) {
            ArraySearchKind.Contains -> OperatorExpEmbeddings.GeIntInt(index, IntLit(0))
            ArraySearchKind.IndexOf -> index
        }
    }
}

/** The static type of the elements of an array of type [type], or `null` for elements that no index read can give. */
private fun StmtConversionContext.arrayElementType(type: ConeKotlinType): TypeEmbedding? {
    val array = type.fullyExpandedType(session).lowerBoundIfFlexible() as? ConeClassLikeType ?: return null
    PrimitiveArrayEmbedding.of(array.classId)?.let { return it.element.type }
    if (array.classId != GenericArrayEmbedding.classId) return null
    val projection = array.typeArguments.single()
    val element = projection.type.takeIf { projection.kind != ProjectionKind.IN && projection.kind != ProjectionKind.STAR }
    return (element?.let(::embedType) ?: buildType { nullableAny() }).takeIf { it.isElementColumnType }
}
