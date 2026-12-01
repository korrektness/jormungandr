/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.core.embeddings.expression.*

internal class ArrayStoreOperands(val index: ExpEmbedding, val sourceValue: ExpEmbedding, private val temporary: VariableEmbedding? = null) {
    val value: ExpEmbedding get() = temporary ?: sourceValue

    fun wrap(store: ExpEmbedding): ExpEmbedding = if (temporary == null) store else blockOf(Declare(temporary, null), store)
}

/** Supplies operands for a receiver-index-value store. A leading value is saved after the receiver, before the index. */
internal fun StmtConversionContext.convertArrayStoreOperands(call: FirFunctionCall): ArrayStoreOperands {
    val arguments = call.resolvedArgumentMapping?.entries
        ?: throw SnaktInternalException(call.source, "Array store has no resolved argument mapping.")
    if (arguments.size != 2) throw SnaktInternalException(call.source, "Array store has ${arguments.size} operands, expected 2.")
    val first = arguments.first()
    val second = arguments.last()
    val leading = convert(first.key)
    val trailing = convert(second.key)
    if (first.value.name.asString() == "index") return ArrayStoreOperands(leading, trailing)
    val saved = freshAnonVar(leading.type)
    return ArrayStoreOperands(blockOf(Assign(saved, leading), trailing), leading, saved)
}
