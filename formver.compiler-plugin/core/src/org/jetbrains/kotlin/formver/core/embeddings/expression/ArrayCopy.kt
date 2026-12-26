/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.expression

import org.jetbrains.kotlin.formver.core.embeddings.ExpVisitor
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding

/**
 * The allocation of the array [result] by `copyOf` or `copyOfRange` on [array]. [arguments] are in source evaluation order,
 * each with the name of its parameter; the linearization supplies omitted bounds. [primitive] is the class of a primitive
 * array and `null` for `Array<T>`, and [keptElementType] the static type of the elements the copy keeps where the type of
 * [result] is weaker. A read of an array that is not owned gives unknown elements: [arrayOwned] says whether [array] is
 * owned, and [arrayHeld] whether it is a held array.
 */
data class ArrayCopy(
    val array: ExpEmbedding,
    val arguments: List<Pair<String, ExpEmbedding>>,
    val primitive: PrimitiveArrayEmbedding?,
    val result: VariableEmbedding,
    val arrayOwned: Boolean,
    val arrayHeld: Boolean,
    val keptElementType: TypeEmbedding?,
) : PlainNode {
    override val type get() = result.type
    override fun children() = sequenceOf(array) + arguments.asSequence().map { it.second }
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitArrayCopy(this)
}
