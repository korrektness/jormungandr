/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.fir.expressions.FirSpreadArgumentExpression
import org.jetbrains.kotlin.fir.expressions.FirVarargArgumentsExpression
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.VarargArray
import org.jetbrains.kotlin.formver.core.embeddings.expression.VarargPart
import org.jetbrains.kotlin.formver.core.embeddings.expression.blockOf
import org.jetbrains.kotlin.formver.core.embeddings.expression.withInvariants
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding

/**
 * The fresh array of type [type] that [call] passes for a vararg parameter: the elements of [argument] in order, or
 * none when the argument is omitted. A spread `*a` contributes a copy of the elements of `a`.
 */
fun StmtConversionContext.convertVarargArray(
    call: FirElement,
    argument: FirVarargArgumentsExpression?,
    type: TypeEmbedding,
): ExpEmbedding {
    val parts = argument?.arguments.orEmpty().map { element ->
        if (element is FirSpreadArgumentExpression) {
            VarargPart.Spread(convert(element.expression), ownsBefore(call, element.expression))
        } else {
            VarargPart.Element(convertExpecting(element, argument?.coneElementTypeOrNull))
        }
    }
    val array = freshAnonVar(type)
    return blockOf(VarargArray(array, parts), array.withInvariants(typeResolver) {
        proven = true
        access = true
    })
}

private val arrayOfFactories =
    setOf("arrayOf") + listOf("boolean", "byte", "char", "short", "int", "long", "float", "double").map { "${it}ArrayOf" }

/** Whether [this] is a Kotlin library factory that returns the array of its vararg argument. */
fun FirCallableSymbol<*>.isArrayOfFactory(): Boolean = callableId.let {
    it?.packageName == FqName("kotlin") && it.className == null && it.callableName.asString() in arrayOfFactories
}

/** Converts a call of a factory for which [isArrayOfFactory] holds. */
fun StmtConversionContext.convertArrayOf(call: FirFunctionCall): ExpEmbedding = convertVarargArray(
    call, call.arguments.singleOrNull() as? FirVarargArgumentsExpression, embedType(call.resolvedType),
)

/** The value [call] passes for [parameter] of type [type], which it omits and which has no default value. */
fun StmtConversionContext.omittedArgument(call: FirElement, parameter: FirValueParameterSymbol, type: TypeEmbedding): ExpEmbedding {
    if (!parameter.isVararg) {
        throw SnaktInternalException(call.source, "Omitted parameter `${parameter.name}` is not vararg and has no default value.")
    }
    return convertVarargArray(call, null, type)
}
