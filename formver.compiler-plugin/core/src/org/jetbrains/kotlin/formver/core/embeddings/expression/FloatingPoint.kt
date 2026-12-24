/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.expression

import org.jetbrains.kotlin.formver.core.domains.FloatingFact
import org.jetbrains.kotlin.formver.core.embeddings.ExpVisitor
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding

/**
 * An application of the bodiless function that stands for [operation], a floating point operation or the
 * `hashCode` of a value whose equal values are the same reference. Equal
 * operations on equal references give equal results, and nothing else is known about the result beyond its [type] and
 * [fact].
 */
data class FloatingOperation(
    val operation: String,
    val args: List<ExpEmbedding>,
    override val type: TypeEmbedding,
    val fact: FloatingFact? = null,
) : ExpEmbedding {
    override fun children(): Sequence<ExpEmbedding> = args.asSequence()
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitFloatingOperation(this)
}
