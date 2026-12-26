/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.expression

import org.jetbrains.kotlin.formver.core.embeddings.ExpVisitor
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType

/**
 * A read of a `StringBuilder`, which changes nothing. [receiverOwned] says whether the uniqueness checker finds [builder]
 * `Unique` before the read: only then does it give the contents. An update is an [Invocation] of
 * [InvocationTarget.BuilderWrite].
 */
sealed interface StringBuilderRead : PlainNode {
    val builder: ExpEmbedding
    val receiverOwned: Boolean
}

/** The number of characters in a `StringBuilder`. */
data class StringBuilderLength(override val builder: ExpEmbedding, override val receiverOwned: Boolean) :
    StringBuilderRead {
    override val type: TypeEmbedding = buildType { int() }

    override fun children(): Sequence<ExpEmbedding> = sequenceOf(builder)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitStringBuilderLength(this)
}

/** The contents of a `StringBuilder`, as a `String`. */
data class StringBuilderToString(override val builder: ExpEmbedding, override val receiverOwned: Boolean) :
    StringBuilderRead {
    override val type: TypeEmbedding = buildType { string() }

    override fun children(): Sequence<ExpEmbedding> = sequenceOf(builder)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitStringBuilderToString(this)
}
