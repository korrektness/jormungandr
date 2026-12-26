/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.expressions.FirCall
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.types.ConeFlexibleType
import org.jetbrains.kotlin.fir.types.isNonPrimitiveArray
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.fir.expressions.FirSpreadArgumentExpression
import org.jetbrains.kotlin.fir.expressions.FirVarargArgumentsExpression
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.core.embeddings.expression.Elvis
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.VarargArray
import org.jetbrains.kotlin.formver.core.embeddings.expression.VarargPart
import org.jetbrains.kotlin.formver.core.embeddings.expression.blockOf
import org.jetbrains.kotlin.formver.core.embeddings.expression.withInvariants
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding

/**
 * The fresh array of type [type] that [call] passes for a vararg parameter: the elements of [argument] in order, or
 * none when the argument is omitted. A spread `*a` contributes a copy of the elements of `a`. When a platform-typed `a` is
 * null, the call throws, except that a null `Array` spread next to other arguments contributes no elements.
 */
fun StmtConversionContext.convertVarargArray(
    call: FirElement,
    argument: FirVarargArgumentsExpression?,
    type: TypeEmbedding,
): ExpEmbedding {
    val elements = argument?.arguments.orEmpty()
    val declared = (call as? FirCall)?.declaredParameterTypes().orEmpty()
    val parts = elements.map { element ->
        executionAudit.evaluate(element)
        if (element is FirSpreadArgumentExpression) {
            VarargPart.Spread(convertSpread(call, element.expression, isOnlyElement = elements.size == 1), ownershipBefore(call, element.expression) == Ownership.Owned)
        } else {
            val value = convertExpecting(element, declared.getValue(element))
            VarargPart.Element(value, elementUse(call, element).denotes)
        }
    }
    val array = freshAnonVar(type)
    return blockOf(VarargArray(array, parts), array.withInvariants {
        proven = true
    })
}

/** The array of type [type] that [call] passes for the elements of [argument], as an operand. */
internal fun StmtConversionContext.varargOperand(call: FirElement, argument: FirVarargArgumentsExpression, type: TypeEmbedding) =
    CallOperand(argument, convertVarargArray(call, argument, type))

private fun StmtConversionContext.convertSpread(call: FirElement, array: FirExpression, isOnlyElement: Boolean): ExpEmbedding {
    val type = (array.resolvedType as? ConeFlexibleType)?.lowerBound ?: return convert(array)
    if (isOnlyElement || !type.isNonPrimitiveArray) return convertExpecting(array, type)
    val nonNull = embedType(type)
    return Elvis(convert(array), convertVarargArray(call, null, nonNull), nonNull)
}

private val arrayOfFactories =
    setOf("arrayOf") + listOf("byte", "char", "short", "int", "long").map { "${it}ArrayOf" }

/**
 * The array of its arguments for a [call] of the Kotlin library factory [symbol], or null when [symbol] is no factory of
 * an array with an element model.
 */
fun StmtConversionContext.convertArrayOf(call: FirFunctionCall, symbol: FirCallableSymbol<*>): ExpEmbedding? {
    val id = symbol.callableId ?: return null
    if (id.packageName != FqName("kotlin") || id.className != null || id.callableName.asString() !in arrayOfFactories) return null
    return convertVarargArray(call, call.arguments.singleOrNull() as? FirVarargArgumentsExpression, embedType(call.resolvedType))
}

/** The value [call] passes for [parameter] of type [type], which it omits and which has no default value. */
fun StmtConversionContext.omittedArgument(call: FirElement, parameter: FirValueParameterSymbol, type: TypeEmbedding): ExpEmbedding {
    if (!parameter.isVararg) {
        throw SnaktInternalException(call.source, "Omitted parameter `${parameter.name}` is not vararg and has no default value.")
    }
    return convertVarargArray(call, null, type)
}
