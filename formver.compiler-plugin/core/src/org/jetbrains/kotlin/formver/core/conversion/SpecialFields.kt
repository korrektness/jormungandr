/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion


import org.jetbrains.kotlin.formver.core.embeddings.ModelOrigin
import org.jetbrains.kotlin.formver.core.embeddings.modelOrigin
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.embeddings.types.injection
import org.jetbrains.kotlin.formver.core.names.SpecialFieldName
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Position
import org.jetbrains.kotlin.formver.viper.ast.Type

/** A property of library objects. Its value is in the shared state, even for an object that the function owns. */
class SpecialField(
    baseName: String,
    override val type: TypeEmbedding,
    override val viperType: Type,
    override val includeInShortDump: Boolean = false,
    override val modelOrigin: ModelOrigin? = null,
    private val observed: (Exp, Position) -> Exp = { value, _ -> value },
) : FieldEmbedding {
    override val name: SymbolicName = SpecialFieldName(baseName)
    override val accessPolicy: AccessPolicy = AccessPolicy.SHARED_STATE

    override fun sharedValue(stored: Exp, pos: Position): Exp = observed(super.sharedValue(stored, pos), pos)
}

/** The number of elements of a collection. A read of a negative value gives 0. */
val CollectionSizeFieldEmbedding: FieldEmbedding = SpecialField(
    baseName = "size",
    type = buildType { int() },
    viperType = Type.Ref,
    includeInShortDump = true,
    modelOrigin = buildType { int() }.modelOrigin("size", null, readOnly = true),
) { value, pos ->
    val int = buildType { int() }.injection
    val zero = Exp.IntLit(0, pos)
    Exp.TernaryExp(Exp.GeCmp(int.fromRef(value, pos = pos), zero, pos), value, int.toRef(zero, pos = pos), pos)
}
