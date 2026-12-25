/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding

/** [read] of the element that [call] gets from [receiver], given the converted array and index. */
internal fun StmtConversionContext.convertArrayRead(
    call: FirFunctionCall, receiver: FirExpression, read: (array: ExpEmbedding, index: ExpEmbedding) -> ExpEmbedding,
): ExpEmbedding = evaluateOperands(listOf(operandOf(call, receiver), operandOf(call, call.argumentList.arguments.single())))
    .around { (array, index) -> withConstantElement(receiver, index) { read(array, it) } }

/** The operands of an array store, whose [declarations] evaluate what precedes the store. [sourceValue] is the stored expression. */
internal class ArrayStoreOperands(
    val array: ExpEmbedding, val index: ExpEmbedding, val value: ExpEmbedding, val sourceValue: ExpEmbedding,
    private val declarations: List<Declare> = emptyList(),
) {
    fun wrap(store: ExpEmbedding): ExpEmbedding = if (declarations.isEmpty()) store else (declarations + store).toBlock()
}

/** Supplies operands for a receiver-index-value store. A leading value is saved after the receiver, before the index. */
internal fun StmtConversionContext.convertArrayStoreOperands(call: FirFunctionCall, receiver: FirExpression): ArrayStoreOperands {
    val arguments = call.resolvedArgumentMapping?.entries
        ?: throw SnaktInternalException(call.source, "Array store has no resolved argument mapping.")
    if (arguments.size != 2) throw SnaktInternalException(call.source, "Array store has ${arguments.size} operands, expected 2.")
    val indexFirst = arguments.first().value.name.asString() == "index"
    val array = operandOf(call, receiver)
    val leading = operandOf(call, arguments.first().key)
    val trailing = operandOf(call, arguments.last().key)
    if (array.deferredCheck != null) {
        val evaluated = evaluateOperands(listOf(array, leading, trailing))
        val (checkedArray, first, second) = evaluated.values
        return if (indexFirst) ArrayStoreOperands(checkedArray, first, second, trailing.value, evaluated.declarations)
        else ArrayStoreOperands(checkedArray, second, first, leading.value, evaluated.declarations)
    }
    executionAudit.exempt(call)
    if (indexFirst) return ArrayStoreOperands(array.value, leading.value, trailing.value, trailing.value)
    val saved = declareAnonVar(leading.value.type, leading.value)
    val index = blockOf(saved, trailing.value)
    return ArrayStoreOperands(array.value, index, saved.variable, leading.value)
}

/**
 * The store of [operands] to an element of the array [receiver], whose class is [arrayClass], or `Array<T>` when that is `null`.
 * [owned] says whether the function owns the array.
 */
internal fun StmtConversionContext.elementWrite(
    operands: ArrayStoreOperands, receiver: FirExpression, arrayClass: PrimitiveArrayEmbedding?, owned: Boolean,
): Invocation = writeElement(
    operands.array, operands.index, operands.value,
    InvocationTarget.ElementWrite(
        arrayClass, owned, operands.sourceValue, receiver.arraySymbol(), writesArraysPointwise, isHeld(receiver), markedHolder(receiver),
    ),
)
