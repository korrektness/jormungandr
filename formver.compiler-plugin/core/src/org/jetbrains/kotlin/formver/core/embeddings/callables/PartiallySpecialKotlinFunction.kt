/*
 * Copyright 2010-2024 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.callables

import org.jetbrains.kotlin.formver.core.conversion.StmtConversionContext
import org.jetbrains.kotlin.formver.core.conversion.resourceExhaustionExit
import org.jetbrains.kotlin.formver.core.conversion.unconstrainedValue
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.NonDeterministically
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings
import org.jetbrains.kotlin.formver.core.embeddings.expression.UnmodeledEffect
import org.jetbrains.kotlin.formver.core.embeddings.expression.toBlock
import org.jetbrains.kotlin.formver.core.embeddings.types.BooleanTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.ByteTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.CharTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.IntTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.LongTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.NothingTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.PretypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.ShortTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.StringTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.UByteTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.UIntTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.ULongTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.UShortTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildFunctionPretype
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.embeddings.types.equalToType
import org.jetbrains.kotlin.formver.core.embeddings.types.nullableAny
import org.jetbrains.kotlin.formver.core.names.embedName
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.name.StandardClassIds

/**
 * Base class for implementations of `PartiallySpecialKotlinFunction`s.
 */
abstract class AbstractPartiallySpecialKotlinFunction(
    vararg packageName: String,
    override val className: String? = null,
    override val name: String,
) : PartiallySpecialKotlinFunction {
    private var _baseEmbedding: CallableEmbedding? = null
    override val baseEmbedding
        get() = _baseEmbedding

    override val packageName = packageName.toList()

    override fun initBaseEmbedding(embedding: CallableEmbedding) {
        check(_baseEmbedding == null) { "Base embedding for partially special function $name already initialized." }
        _baseEmbedding = embedding
    }
}

/** The types whose values, and `null`, `String.plus` converts without running code of the program. */
private val libraryValuePretypes: Set<PretypeEmbedding> = setOf(
    NothingTypeEmbedding, BooleanTypeEmbedding, CharTypeEmbedding, StringTypeEmbedding,
    ByteTypeEmbedding, ShortTypeEmbedding, IntTypeEmbedding, LongTypeEmbedding,
    UByteTypeEmbedding, UShortTypeEmbedding, UIntTypeEmbedding, ULongTypeEmbedding,
    ClassTypeEmbedding(StandardClassIds.Float.embedName()), ClassTypeEmbedding(StandardClassIds.Double.embedName()),
)

class StringPlusAnyFunction : AbstractPartiallySpecialKotlinFunction("kotlin", className = "String", name = "plus") {
    override fun tryInsertCall(args: List<ExpEmbedding>, ctx: StmtConversionContext): ExpEmbedding? {
        val argType = args[1].type
        return when {
            argType.equalToType { string() } -> OperatorExpEmbeddings.AddStringString(args[0], args[1], exceptionalExit = ctx.resourceExhaustionExit())
            argType.equalToType { char() } -> OperatorExpEmbeddings.AddStringChar(args[0], args[1], exceptionalExit = ctx.resourceExhaustionExit())
            argType.pretype in libraryValuePretypes ->
                listOfNotNull(
                    args[0], args[1], UnmodeledEffect,
                    NonDeterministically(ctx.resourceExhaustionExit()).takeIf { ctx.activeCatchLabels.isNotEmpty() },
                    ctx.unconstrainedValue(buildType { string() }),
                ).toBlock()
            else -> null
        }
    }

    override val callableType = buildFunctionPretype {
        withDispatchReceiver { string() }
        withParam { nullableAny() }
        withReturnType { string() }
    }
}

/**
 * Here all the partially special functions are stored.
 * Since a partially special function has a state (its base embedding) we can't use a static variable here,
 * but those functions are generated once per run anyway.
 */
object PartiallySpecialKotlinFunctions {
    fun generateAllByName(): Map<SymbolicName, PartiallySpecialKotlinFunction> =
        buildList {
            add(StringPlusAnyFunction())
        }.associateBy { it.embedName() }
}
