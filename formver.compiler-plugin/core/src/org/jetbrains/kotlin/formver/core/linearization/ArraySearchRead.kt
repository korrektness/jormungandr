/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.linearization

import org.jetbrains.kotlin.formver.core.conversion.TypeResolver
import org.jetbrains.kotlin.formver.core.conversion.isElementColumnType
import org.jetbrains.kotlin.formver.core.domains.ArraySearch
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain
import org.jetbrains.kotlin.formver.core.embeddings.types.GenericArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.conversion.ElementColumn
import org.jetbrains.kotlin.formver.core.embeddings.types.contentsField
import org.jetbrains.kotlin.formver.core.embeddings.types.injection
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Position

/** The boxed index of [value] in the shared [array] of [arrayClass], or `null` when no column holds its elements of [elementType]. */
internal fun TypeResolver.sharedIndexOf(
    array: Exp, arrayClass: PrimitiveArrayEmbedding?, value: Exp, elementType: TypeEmbedding, pos: Position,
): Exp? {
    if (!sharedColumns.tracksElements(ElementColumn(arrayClass)) || !elementType.isElementColumnType) return null
    val elements = sharedColumns.elementsOf(array, ElementColumn(arrayClass), pos)
    val index = arraySearches.indexOf(ArraySearch.SharedElements(elementType.runtimeType), elements, sizeOf(array, arrayClass, pos), value, pos)
    return RuntimeTypeDomain.intInjection.toRef(index, pos = pos)
}

/**
 * The index of [value] in the contents of the owned [array] of [arrayClass], with the predicate that the read needs. The
 * elements, of [elementType], are compared in the form in which a specification reads them.
 */
internal fun TypeResolver.ownedIndexOf(
    array: Exp, arrayClass: PrimitiveArrayEmbedding?, value: Exp, elementType: TypeEmbedding, pos: Position,
): Pair<Exp.PredicateAccess, Exp> {
    if (arrayClass != null) {
        val unboxed = arrayClass.element.type.injection.fromRef(value, pos = pos)
        return arrayClass.uniquePredicateAccess(array, pos) to
            arraySearches.indexOf(ArraySearch.Values, array.fieldAccess(contentsField, pos), sizeOf(array, arrayClass, pos), unboxed, pos)
    }
    val search = if (canProjectCollectionElement(elementType)) {
        collectionElementTypes.add(elementType)
        ArraySearch.CollectionElements(elementType.runtimeType)
    } else ArraySearch.References
    return GenericArrayEmbedding.uniquePredicateAccess(array, pos) to
        arraySearches.indexOf(search, array.fieldAccess(GenericArrayEmbedding.contentsField, pos), sizeOf(array, null, pos), value, pos)
}

private fun sizeOf(array: Exp, arrayClass: PrimitiveArrayEmbedding?, pos: Position): Exp =
    if (arrayClass == null) GenericArrayEmbedding.arraySize(array, pos) else PrimitiveArrayEmbedding.arraySize(array, pos)
