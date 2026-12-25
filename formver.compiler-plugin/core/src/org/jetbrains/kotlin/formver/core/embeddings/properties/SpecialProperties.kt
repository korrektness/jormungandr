/*
 * Copyright 2010-2025 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.properties


import org.jetbrains.kotlin.formver.intrinsics.plugin.primitiveArrayClassIds
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.resolve.toClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.formver.common.isLibraryDeclaration
import org.jetbrains.kotlin.formver.core.conversion.CollectionSizeFieldEmbedding
import org.jetbrains.kotlin.formver.core.conversion.TypeResolver
import org.jetbrains.kotlin.formver.core.embeddings.types.IntTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.asTypeEmbedding
import org.jetbrains.kotlin.formver.core.kotlinCallableId
import org.jetbrains.kotlin.formver.core.names.MemberEmbeddingPolicy
import org.jetbrains.kotlin.formver.core.names.NameMatcher
import org.jetbrains.kotlin.formver.core.names.embedMemberBackingFieldName
import org.jetbrains.kotlin.formver.core.names.memberCallableId
import org.jetbrains.kotlin.formver.core.names.embedName
import org.jetbrains.kotlin.formver.uniqueness.plugin.multisetClassId
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.Name

abstract class SpecialProperty(val property: PropertyEmbedding) {
    context(typeResolver: TypeResolver, session: FirSession)
    abstract fun match(symbol: FirPropertySymbol): Boolean
}


object StringSizeProperty :
    SpecialProperty(
        PropertyEmbedding(
            LengthFieldGetter,
            setter = null,
            hasDefaultBehaviour = true,
            isUnique = true,
            isVal = true,
            type = IntTypeEmbedding.asTypeEmbedding()
        )
    ) {
    context(typeResolver: TypeResolver, session: FirSession)
    override fun match(symbol: FirPropertySymbol): Boolean = symbol.callableId == kotlinCallableId("String", "length")
}

object GenericArraySizeProperty : SpecialProperty(
    PropertyEmbedding(GenericArraySizeGetter, setter = null, hasDefaultBehaviour = true,
        isUnique = false, isVal = true, type = IntTypeEmbedding.asTypeEmbedding())
) {
    context(typeResolver: TypeResolver, session: FirSession)
    override fun match(symbol: FirPropertySymbol): Boolean = symbol.callableId == kotlinCallableId("Array", "size")
}

object PrimitiveArraySizeProperty :
    SpecialProperty(
        PropertyEmbedding(
            PrimitiveArraySizeGetter,
            setter = null,
            hasDefaultBehaviour = true,
            isUnique = false,
            isVal = true,
            type = IntTypeEmbedding.asTypeEmbedding()
        )
    ) {
    context(typeResolver: TypeResolver, session: FirSession)
    override fun match(symbol: FirPropertySymbol): Boolean =
        symbol.callableId?.let { it.classId in primitiveArrayClassIds && it.callableName.asString() == "size" } == true
}

object MultisetSizeProperty :
    SpecialProperty(
        PropertyEmbedding(
            MultisetSizeGetter,
            setter = null,
            hasDefaultBehaviour = true,
            isUnique = false,
            isVal = true,
            type = IntTypeEmbedding.asTypeEmbedding()
        )
    ) {
    private val callableId = CallableId(multisetClassId, Name.identifier("size"))

    context(typeResolver: TypeResolver, session: FirSession)
    override fun match(symbol: FirPropertySymbol): Boolean = symbol.callableId == callableId
}

/** `size` as a library collection type declares it. A `size` that a class of the program declares is a property like any other. */
object CollectionSizeProperty :
    SpecialProperty(
        PropertyEmbedding(
            BackingFieldGetter(CollectionSizeFieldEmbedding),
            setter = null,
            hasDefaultBehaviour = true,
            isUnique = true,
            isVal = true,
            type = CollectionSizeFieldEmbedding.type,
        )
    ) {
    context(typeResolver: TypeResolver, session: FirSession)
    override fun match(symbol: FirPropertySymbol): Boolean {
        if (!symbol.isLibraryDeclaration()) return false
        val classSymbol = symbol.dispatchReceiverType?.toClassSymbol(session) as? FirRegularClassSymbol ?: return false

        val embedding = typeResolver.lookupClassTypeEmbedding(classSymbol.classId.embedName()) ?: return false
        val scopedName = symbol.memberCallableId.embedMemberBackingFieldName(
            MemberEmbeddingPolicy.BACKING_FIELD
        )
        NameMatcher.Companion.matchClassScope(scopedName) {
            ifBackingFieldName("size") {
                val result = typeResolver.isCollectionInheritor(embedding)
                return result
            }
            return false
        }
    }
}


object SpecialProperties {

    val all: List<SpecialProperty> = listOf(StringSizeProperty, PrimitiveArraySizeProperty, GenericArraySizeProperty, MultisetSizeProperty, CollectionSizeProperty)

    context(typeResolver: TypeResolver, session: FirSession)
    fun lookup(symbol: FirPropertySymbol): PropertyEmbedding? = all.firstOrNull { it.match(symbol) }?.property

}
