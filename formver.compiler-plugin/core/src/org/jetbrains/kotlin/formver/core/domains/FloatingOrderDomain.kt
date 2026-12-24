/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.domains

import org.jetbrains.kotlin.formver.core.names.DomainName
import org.jetbrains.kotlin.formver.core.names.QualifiedDomainFuncName
import org.jetbrains.kotlin.formver.core.names.UnqualifiedDomainFuncName
import org.jetbrains.kotlin.formver.viper.ast.*

/**
 * The IEEE 754 order of the values of one floating point type: `isNaN(x)`, and `rank(x)`, an integer that orders the
 * values other than NaN from negative to positive infinity. `0.0` and `-0.0` have the same rank. Nothing relates the
 * ranks of a `Float` and a `Double`, and nothing is known about the rank of a NaN.
 */
object FloatingOrderDomain : BuiltinDomain(DomainName("FloatingOrder")) {
    private val value = domainVar("value", Type.Ref).decl()
    private val isNaN = function("isNaN", Type.Bool)
    private val rank = function("rank", Type.Int)

    private fun function(functionName: String, result: Type) = DomainFunc(
        QualifiedDomainFuncName(name, UnqualifiedDomainFuncName(functionName)), name, listOf(value), emptyList(), result, false,
    )

    override val typeVars: List<Type.TypeVar> = emptyList()
    override val functions: List<DomainFunc> = listOf(isNaN, rank)
    override val axioms: List<DomainAxiom> = emptyList()

    fun isNaN(value: Exp): Exp = isNaN.toFuncApp(listOf(value), Position.NoPosition, Info.NoInfo)

    fun rank(value: Exp): Exp = rank.toFuncApp(listOf(value), Position.NoPosition, Info.NoInfo)
}

/** What the result of a floating point operation says about the [FloatingOrderDomain] order of its operands or of itself. */
sealed interface FloatingFact {
    fun about(args: List<Exp>, result: Exp): Exp
}

/** A primitive comparison of two values of one floating point type, which is false when either is NaN. */
enum class FloatingComparison(private val ofRanks: (Exp, Exp) -> Exp) : FloatingFact {
    LT({ a, b -> a lt b }),
    LT_EQ({ a, b -> a le b }),
    GT({ a, b -> a gt b }),
    GT_EQ({ a, b -> a ge b }),
    EQ({ a, b -> a eq b });

    override fun about(args: List<Exp>, result: Exp): Exp {
        val (left, right) = args
        val ordered = !FloatingOrderDomain.isNaN(left) and !FloatingOrderDomain.isNaN(right)
        return RuntimeTypeDomain.boolInjection.fromRef(result) eq
                (ordered and ofRanks(FloatingOrderDomain.rank(left), FloatingOrderDomain.rank(right)))
    }
}

/** The classification of a floating point value as NaN. */
data object FloatingNaNTest : FloatingFact {
    override fun about(args: List<Exp>, result: Exp): Exp =
        RuntimeTypeDomain.boolInjection.fromRef(result) eq FloatingOrderDomain.isNaN(args.single())
}

/** A literal other than NaN, with the [rank] of its value among the values of `Double`. */
data class FloatingLiteralRank(val rank: Long) : FloatingFact {
    override fun about(args: List<Exp>, result: Exp): Exp =
        !FloatingOrderDomain.isNaN(result) and (FloatingOrderDomain.rank(result) eq Exp.IntLit(rank))

    companion object {
        /** The fact for a `Double` or `Float` [value], or null for NaN. */
        fun of(value: Number): FloatingLiteralRank? {
            val double = value.toDouble()
            if (double.isNaN()) return null
            val magnitude = double.toRawBits() and Long.MAX_VALUE
            return FloatingLiteralRank(if (double < 0.0) -magnitude else magnitude)
        }
    }
}
