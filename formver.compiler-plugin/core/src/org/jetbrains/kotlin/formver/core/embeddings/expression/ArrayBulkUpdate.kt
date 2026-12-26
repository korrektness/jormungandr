/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.expression

import org.jetbrains.kotlin.formver.core.embeddings.ExpVisitor
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.intrinsics.plugin.ArrayBulk

/**
 * Arguments retain source evaluation order; omitted bounds are supplied by the intrinsic. [primitive] is the class of a
 * primitive array operation and `null` for `Array<T>`. [result] is the array a copying operation allocates,
 * and [keptElementType] the static type of the elements it keeps where the type of [result] is weaker.
 * A read of an array that is not owned gives unknown elements, and a write to one is dropped: [arrayOwned] says whether
 * [array] is owned and [destinationOwned] whether [destination] is. [mayThrow] says that the array written to may have a
 * component type that excludes a value written, and [exit] is how the operation leaves then, or `null` where no code can see that.
 */
data class ArrayBulkUpdate(
    val kind: ArrayBulk,
    val array: ExpEmbedding,
    val arguments: List<Pair<String, ExpEmbedding>>,
    val primitive: PrimitiveArrayEmbedding?,
    val result: VariableEmbedding? = null,
    val arrayOwned: Boolean,
    val destinationOwned: Boolean = false,
    val arrayHeld: Boolean = false,
    val keptElementType: TypeEmbedding? = null,
    val mayThrow: Boolean = false,
    val exit: ExpEmbedding? = null,
) : WriteNode {
    val destination: ExpEmbedding get() = arguments.single { it.first == "destination" }.second
    override val type get() = result?.type ?: if (kind == ArrayBulk.CopyInto) destination.type else buildType { unit() }
    override fun children() = sequenceOf(array) + arguments.asSequence().map { it.second }
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitArrayBulkUpdate(this)
}
