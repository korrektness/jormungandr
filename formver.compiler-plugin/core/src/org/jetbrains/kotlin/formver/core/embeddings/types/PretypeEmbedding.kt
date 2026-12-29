/*
 * Copyright 2010-2024 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.types

import org.jetbrains.kotlin.formver.core.domains.Injection
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain
import org.jetbrains.kotlin.formver.core.embeddings.expression.debug.PlaintextLeaf
import org.jetbrains.kotlin.formver.core.embeddings.expression.debug.TreeView
import org.jetbrains.kotlin.formver.core.names.PretypeName
import org.jetbrains.kotlin.formver.viper.NameResolver
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.mangled

/**
 * A representation of a Kotlin type without nullability and uniqueness information.
 *
 * We explicitly choose not to make this a subtype of `TypeEmbedding`, even though there is a simple way of treating
 * every `PretypeEmbedding` as a `TypeEmbedding`: the goal of the separation into types and pretypes is to avoid
 * one showing up where the other is expected.  For example, the naming systems are different, and the equality
 * comparisons would not work.
 *
 * All pretype embeddings must be `data` classes or objects!
 */
interface PretypeEmbedding : RuntimeTypeHolder, TypeInvariantHolder {
    val name: SymbolicName

    context(nameResolver: NameResolver)
    override val debugTreeView: TreeView
        get() = PlaintextLeaf(name.mangled)

    override fun subTypeInvariant(): TypeInvariantEmbedding = SubTypeInvariantEmbedding(this)
}

/** The embedding of a Kotlin `ValueType`: a value of this type, nullable or not, carries no object. */
sealed interface ValueTypeEmbedding : PretypeEmbedding {
    /** How a non-null value is stored in a `Ref`, or `null` for a type whose value has no Viper representation of its own. */
    val injection: Injection?
}

data object UnitTypeEmbedding : ValueTypeEmbedding {
    override val runtimeType = RuntimeTypeDomain.unitType()
    override val name = PretypeName("Unit")
    override val injection: Injection? = null
}

data object NothingTypeEmbedding : PretypeEmbedding {
    override val runtimeType = RuntimeTypeDomain.nothingType()
    override val name = PretypeName("Nothing")

    override fun pureInvariants(): List<TypeInvariantEmbedding> = listOf(FalseTypeInvariant)
}

data object AnyTypeEmbedding : PretypeEmbedding {
    override val runtimeType = RuntimeTypeDomain.anyType()
    override val name = PretypeName("Any")
}

data object IntTypeEmbedding : ValueTypeEmbedding {
    override val runtimeType = RuntimeTypeDomain.intType()
    override val name = PretypeName("Int")
    override val injection = RuntimeTypeDomain.intInjection
}

data object LongTypeEmbedding : ValueTypeEmbedding {
    override val runtimeType = RuntimeTypeDomain.longType()
    override val name = PretypeName("Long")
    override val injection = RuntimeTypeDomain.longInjection
}

data object ShortTypeEmbedding : ValueTypeEmbedding {
    override val runtimeType = RuntimeTypeDomain.shortType()
    override val name = PretypeName("Short")
    override val injection = RuntimeTypeDomain.shortInjection
}

data object ByteTypeEmbedding : ValueTypeEmbedding {
    override val runtimeType = RuntimeTypeDomain.byteType()
    override val name = PretypeName("Byte")
    override val injection = RuntimeTypeDomain.byteInjection
}

data object UByteTypeEmbedding : ValueTypeEmbedding {
    override val runtimeType = RuntimeTypeDomain.ubyteType()
    override val name = PretypeName("UByte")
    override val injection = RuntimeTypeDomain.ubyteInjection
}

data object UShortTypeEmbedding : ValueTypeEmbedding {
    override val runtimeType = RuntimeTypeDomain.ushortType()
    override val name = PretypeName("UShort")
    override val injection = RuntimeTypeDomain.ushortInjection
}

data object UIntTypeEmbedding : ValueTypeEmbedding {
    override val runtimeType = RuntimeTypeDomain.uintType()
    override val name = PretypeName("UInt")
    override val injection = RuntimeTypeDomain.uintInjection
}

data object ULongTypeEmbedding : ValueTypeEmbedding {
    override val runtimeType = RuntimeTypeDomain.ulongType()
    override val name = PretypeName("ULong")
    override val injection = RuntimeTypeDomain.ulongInjection
}

data object BooleanTypeEmbedding : ValueTypeEmbedding {
    override val runtimeType = RuntimeTypeDomain.boolType()
    override val name = PretypeName("Boolean")
    override val injection = RuntimeTypeDomain.boolInjection
}

data object CharTypeEmbedding : ValueTypeEmbedding {
    override val runtimeType = RuntimeTypeDomain.charType()
    override val name = PretypeName("Char")
    override val injection = RuntimeTypeDomain.charInjection
}

data object StringTypeEmbedding : ValueTypeEmbedding {
    override val runtimeType = RuntimeTypeDomain.stringType()
    override val name = PretypeName("String")
    override val injection = RuntimeTypeDomain.stringInjection
}

/** `Multiset<Int>` from the specification vocabulary; no other element type has an embedding. */
data object MultisetTypeEmbedding : ValueTypeEmbedding {
    override val runtimeType = RuntimeTypeDomain.multisetType()
    override val name = PretypeName("Multiset")
    override val injection = RuntimeTypeDomain.multisetInjection
}

data object IterationSequenceTypeEmbedding : ValueTypeEmbedding {
    override val runtimeType = RuntimeTypeDomain.iterationSequenceType()
    override val name = PretypeName("IterationSequence")
    override val injection = RuntimeTypeDomain.iterationSequenceInjection
}

fun PretypeEmbedding.asTypeEmbedding() = TypeEmbedding(this, TypeEmbeddingFlags(nullable = false))
