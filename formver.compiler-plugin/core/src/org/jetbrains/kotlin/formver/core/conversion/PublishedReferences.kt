/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain.Companion.isOf
import org.jetbrains.kotlin.formver.core.domains.domainVar
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Position
import org.jetbrains.kotlin.formver.viper.ast.Type

private val elementIndex = domainVar("position", Type.Int)

private val PicturedRead.type: TypeEmbedding
    get() = when (this) {
        is PropertyRead -> type
        is ElementRead -> type
    }

/**
 * The reads among [reads] that lead from an object to one about which a class law may be, directly or through further reads.
 * [isRelevant] says whether a law may be about a value of a type, given more classes whose objects lead to such objects.
 */
internal fun readsToLawfulObjects(
    reads: List<PicturedRead>, isRelevant: (TypeEmbedding, List<ClassTypeEmbedding>) -> Boolean,
): List<PicturedRead> {
    var found = emptyList<PicturedRead>()
    while (true) {
        val holders = found.holders()
        val next = reads.filter { isRelevant(it.type, holders) }
        if (next.size == found.size) return found
        found = next
    }
}

/** The classes of the objects on which [this] reads are. */
internal fun List<PicturedRead>.holders(): List<ClassTypeEmbedding> =
    mapNotNull { it.parent.type.pretype as? ClassTypeEmbedding }.distinct()

/**
 * That a shared path has reached the values that each of [reads] gives on the objects that a shared path has reached. An element
 * counts only if it has the type that it is read as, unless the declared type of its array gives that.
 */
internal fun SharedColumns.publishedReferences(reads: List<PicturedRead>): List<Exp> = reads.distinctBy {
    when (it) {
        is PropertyRead -> it.property to null
        is ElementRead -> it.array.property to it.type.runtimeType
    }
}.map(::publishedReference)

private fun SharedColumns.publishedReference(read: PicturedRead): Exp = when (read) {
    is PropertyRead -> Exp.forall(SharedColumns.lawSubject) { holder ->
        val value = simpleTrigger { read.valueOn(holder, this@publishedReference) }
        assumption { isPublished(holder) }
        assumption { holder isOf read.owner }
        isPublished(value)
    }
    is ElementRead -> Exp.forall(SharedColumns.lawSubject, elementIndex) { holder, index ->
        val elements = elementsOf(read.array.valueOn(holder, this@publishedReference), read.column, Position.NoPosition)
        val element = simpleTrigger { Exp.SeqIndex(elements, index) }
        assumption { isPublished(holder) }
        assumption { holder isOf read.array.owner }
        assumption { Exp.LeCmp(Exp.IntLit(0), index) }
        assumption { Exp.LtCmp(index, Exp.SeqLength(elements)) }
        if (!read.array.declaresElementClass) assumption { element isOf read.type.runtimeType }
        isPublished(typedElement(element, read.type, Position.NoPosition))
    }
}

private fun PropertyRead.valueOn(holder: Exp, columns: SharedColumns): Exp =
    field?.let { columns.valueOf(holder, it, Position.NoPosition) } ?: Exp.FuncApp(property.name, listOf(holder), Type.Ref)
