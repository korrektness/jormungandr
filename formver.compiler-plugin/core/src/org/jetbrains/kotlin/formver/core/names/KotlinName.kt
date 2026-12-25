/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.names

import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.unwrapUseSiteSubstitutionOverrides
import org.jetbrains.kotlin.formver.core.embeddings.types.FunctionTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.PretypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.asTypeEmbedding
import org.jetbrains.kotlin.formver.viper.AnyName
import org.jetbrains.kotlin.formver.viper.CandidateName
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name

/**
 * Name corresponding to an entity in the original Kotlin code.
 *
 * This is a little more general than the `Name` type in Kotlin: we also use this
 * to represent getters and setters, for example.
 */
sealed interface KotlinName : SymbolicName

private val plainIdentifier = Regex("[A-Za-z_][A-Za-z0-9_]*")

private fun Int.isPlainIdentifierPart(): Boolean =
    this in 'a'.code..'z'.code || this in 'A'.code..'Z'.code || this in '0'.code..'9'.code || this == '_'.code

/**
 * Spells a Kotlin identifier as a Viper identifier, injectively.
 *
 * An ASCII identifier made of letters, digits and underscores is kept as is. Any other identifier, such as a
 * backtick name, gets a leading `_`, and each code point outside letters, digits and underscores becomes
 * `@<hex>@`, as does a leading digit. Only these spellings contain `@`, so they cannot collide with kept ones,
 * and `$` stays free for separating the parts of long names.
 */
private fun viperSpelling(identifier: String): String {
    if (plainIdentifier.matches(identifier)) return identifier
    return buildString {
        append('_')
        identifier.codePoints().toArray().forEachIndexed { index, codePoint ->
            val leadingDigit = index == 0 && codePoint in '0'.code..'9'.code
            if (codePoint.isPlainIdentifierPart() && !leadingDigit) appendCodePoint(codePoint)
            else append('@').append(Integer.toHexString(codePoint)).append('@')
        }
    }
}

val Name.viperSpelling: String
    get() = viperSpelling(asStringStripSpecialMarkers())

data class SimpleKotlinName(val name: Name) : KotlinName {
    override val inViper: Boolean = false

    override val candidates: List<CandidateName> = nameOnlyCandidates(name.viperSpelling)

    override val children: List<AnyName> = emptyList()
}

abstract class TypedKotlinName(override val nameType: NameType, open val name: Name) : KotlinName {
    override val candidates: List<CandidateName>
        get() = nameWithPrefixCandidates(name.viperSpelling, nameType)

    override val children: List<AnyName> = listOf(nameType)
}

abstract class TypedKotlinNameWithType(
    override val nameType: NameType, open val name: Name, val type: TypeEmbedding
) : KotlinName {
    override val candidates: List<CandidateName>
        get() = buildCandidates {
            +nameWithPrefixCandidates(name.viperSpelling, nameType)
            candidate {
                +nameType
                +name.viperSpelling
                +type.name
            }
        }

    override val children: List<AnyName> = listOf(nameType, type.name)
}

/**
 * The declaration that a name belongs to. Two declarations have different names even when their scopes, spellings and embedded
 * types agree, as for private declarations of two files or overloads that differ in type arguments.
 */
class DeclarationIdentity private constructor(private val symbol: FirCallableSymbol<*>) {
    override fun equals(other: Any?): Boolean = other is DeclarationIdentity && symbol == other.symbol
    override fun hashCode(): Int = symbol.name.hashCode()
    override fun toString(): String = symbol.name.asString()

    companion object {
        /** The identity of the written declaration of [symbol], which its substituted and inherited forms share. */
        fun of(symbol: FirCallableSymbol<*>): DeclarationIdentity =
            DeclarationIdentity(symbol.unwrapUseSiteSubstitutionOverrides().unwrapFakeOverrides())
    }
}

data class FunctionKotlinName(
    override val name: Name, val functionType: FunctionTypeEmbedding, val declaration: DeclarationIdentity? = null,
) :
    TypedKotlinNameWithType(
        NameType.Base.Function, name, functionType.asTypeEmbedding()
    ) {
    override val inViper: Boolean = false
}



data class BackingFieldKotlinName(override val name: Name) : TypedKotlinName(NameType.Member.BackingField, name) {
    override val inViper: Boolean = false
}

data class GetterKotlinName(override val name: Name, val declaration: DeclarationIdentity? = null) : TypedKotlinName(NameType.Member.Getter, name) {
    override val inViper: Boolean = false
}

data class SetterKotlinName(override val name: Name, val declaration: DeclarationIdentity? = null) : TypedKotlinName(NameType.Member.Setter, name) {
    override val inViper: Boolean = false
}

data class ExtensionSetterKotlinName(
    override val name: Name, val functionType: FunctionTypeEmbedding, val declaration: DeclarationIdentity? = null,
) :
    TypedKotlinNameWithType(NameType.Member.ExtensionSetter, name, functionType.asTypeEmbedding()) {
    override val inViper: Boolean = false
}


data class ExtensionGetterKotlinName(
    override val name: Name, val functionType: FunctionTypeEmbedding, val declaration: DeclarationIdentity? = null,
) :
    TypedKotlinNameWithType(NameType.Member.ExtensionGetter, name, functionType.asTypeEmbedding()) {
    override val inViper: Boolean = false
}


data class ClassKotlinName(val name: FqName) : KotlinName {
    override val inViper: Boolean = false
    override val nameType: NameType = NameType.TypeCategory.Class

    constructor(classSegments: List<String>) : this(FqName.fromSegments(classSegments))

    // Nested classes, companion objects included, take one part per segment: a dotted name is not a Viper identifier.
    override val candidates: List<CandidateName> = buildCandidates {
        val segments = name.pathSegments().map { it.viperSpelling }
        candidate {
            +segments
        }
        candidate {
            +nameType
            +segments
        }
    }

    override val children: List<AnyName> = listOf(nameType)
}

data class ConstructorKotlinName(val type: FunctionTypeEmbedding) : KotlinName {
    override val inViper: Boolean = false
    override val nameType: NameType = NameType.Base.Constructor

    override val candidates: List<CandidateName> = buildCandidates {
        candidate {
            +nameType
        }
        candidate {
            +nameType
            +type.returnType.name
        }
        candidate {
            +nameType
            +type.returnType.name
            +"args"
            +type.paramTypes.map { it.name }
        }
    }

    override val children: List<AnyName> = listOf(nameType)
}

data class PretypeName(val name: String) : SymbolicName {
    override val inViper: Boolean = false

    override val candidates: List<CandidateName> = nameOnlyCandidates(name)

    override val children: List<AnyName> = emptyList()
}

data class ListOfNames<T : SymbolicName>(val names: List<T>) : SymbolicName {
    override val nameType: NameType = NameType.TypeCategory.GeneralType
    override val inViper: Boolean = false

    override val candidates: List<CandidateName> = buildCandidates {
        candidate {
            +names
        }
        candidate {
            +nameType
            +names
        }
    }

    override val children: List<AnyName> = names + listOf(nameType)
}

data class FunctionTypeName(val args: ListOfNames<TypeName>, val returns: TypeName) : SymbolicName {
    override val inViper: Boolean = false

    override val candidates: List<CandidateName> = buildCandidates {
        candidate {
            +returns
        }
        candidate {
            +"args"
            +args
            +"ret"
            +returns
        }
    }

    override val children: List<AnyName> = listOf(args, returns)
}

data class TypeName(
    val pretype: PretypeEmbedding,
    val nullable: Boolean,
    val otherComponents: List<PretypeEmbedding> = emptyList(),
) : SymbolicName {
    override val nameType: NameType = NameType.TypeCategory.GeneralType
    override val inViper: Boolean = false

    override val candidates: List<CandidateName> = buildCandidates {
        candidateNoSeparator {
            if (nullable) +"N"
            +pretype.name
            otherComponents.forEach {
                +"And"
                +it.name
            }
        }
    }

    override val children: List<AnyName> = listOf(nameType)
}
