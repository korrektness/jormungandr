/*
 * Copyright 2010-2024 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.expression

import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.core.domains.IntegerBounds
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain.Companion.charInjection
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.asInfo
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain.Companion.intInjection
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain.Companion.longInjection
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain.Companion.iterationSequenceInjection
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain.Companion.multisetInjection
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain.Companion.stringInjection
import org.jetbrains.kotlin.formver.core.embeddings.types.buildFunctionPretype
import org.jetbrains.kotlin.formver.viper.ast.*
import org.jetbrains.kotlin.formver.viper.ast.Exp.Companion.toConjunction

object OperatorExpEmbeddings {

    private fun overflow(value: Exp, operation: String, char: Boolean = false): Exp {
        val condition = if (char) KotlinCondition.IntegerOverflow(operation, "Char", "0", "65535")
        else KotlinCondition.IntegerOverflow(operation, "Int", Int.MIN_VALUE.toString(), Int.MAX_VALUE.toString())
        val bounds = if (char) IntegerBounds.char(value) else IntegerBounds.int(value)
        return Exp.WithInfo(bounds, SourceRole.Arithmetic(condition).asInfo)
    }

    private fun nonzero(value: Exp, operation: String): Exp = Exp.WithInfo(
        value ne 0.toExp(), SourceRole.Arithmetic(KotlinCondition.DivisionByZero(operation)).asInfo
    )

    private fun stringIndex(bound: Exp, kind: KotlinCondition.StringBound): Exp =
        Exp.WithInfo(bound, SourceRole.StringIndexCheck(KotlinCondition.StringIndex("get", "index", kind)).asInfo)

    private fun quotient(a: Exp, b: Exp): Exp {
        fun abs(x: Exp) = Exp.TernaryExp(x lt 0.toExp(), Exp.Minus(x), x)
        val magnitude = Exp.Div(abs(a), abs(b))
        return Exp.TernaryExp(Exp.NeCmp(a lt 0.toExp(), b lt 0.toExp()), Exp.Minus(magnitude), magnitude)
    }

    private val intIntToIntType
        get() = buildFunctionPretype {
            withParam { int() }
            withParam { int() }
            withReturnType { int() }
        }

    val AddIntInt = buildBinaryOperator {
        setName("plusInts")
        setSignature(intIntToIntType)
        viperImplementation { Exp.Add(args[0], args[1], pos, info) }
        additionalConditions {
            precondition { overflow(Exp.Add(intInjection.fromRef(args[0]), intInjection.fromRef(args[1])), "+") }
        }
    }

    fun wrapInt(value: Exp): Exp {
        val modulus = Exp.IntLit(1L shl Int.SIZE_BITS)
        return Exp.TernaryExp(value gt Int.MAX_VALUE.toExp(), Exp.Sub(value, modulus),
            Exp.TernaryExp(value lt Int.MIN_VALUE.toExp(), Exp.Add(value, modulus), value))
    }

    val WrappingAddIntInt = buildBinaryOperator {
        setName("wrappingPlusInts")
        setSignature(intIntToIntType)
        viperImplementation { wrapInt(Exp.Add(args[0], args[1], pos, info)) }
    }

    val WrappingMulIntInt = buildBinaryOperator {
        setName("wrappingTimesInts")
        setSignature(intIntToIntType)
        viperImplementation { IntegerOperators.wrapInto(IntegerKind.Int, Exp.Mul(args[0], args[1]), pos, info) }
    }

    val WrappingSubIntInt = buildBinaryOperator {
        setName("wrappingMinusInts")
        setSignature(intIntToIntType)
        viperImplementation { wrapInt(Exp.Sub(args[0], args[1], pos, info)) }
    }

    val CompareIntInt = buildBinaryOperator {
        setName("compareInts")
        setSignature(intIntToIntType)
        viperImplementation {
            Exp.TernaryExp(
                Exp.LtCmp(args[0], args[1]), (-1).toExp(),
                Exp.TernaryExp(Exp.GtCmp(args[0], args[1]), 1.toExp(), 0.toExp()),
                pos, info
            )
        }
    }

    val SubIntInt = buildBinaryOperator {
        setName("minusInts")
        setSignature(intIntToIntType)
        viperImplementation { Exp.Sub(args[0], args[1], pos, info) }
        additionalConditions {
            precondition { overflow(Exp.Sub(intInjection.fromRef(args[0]), intInjection.fromRef(args[1])), "-") }
        }
    }

    val MulIntInt = buildBinaryOperator {
        setName("timesInts")
        setSignature(intIntToIntType)
        viperImplementation { Exp.Mul(args[0], args[1], pos, info) }
        additionalConditions {
            precondition { overflow(Exp.Mul(intInjection.fromRef(args[0]), intInjection.fromRef(args[1])), "*") }
        }
    }

    val DivIntInt = buildBinaryOperator {
        setName("divInts")
        setSignature(intIntToIntType)
        viperImplementation { quotient(args[0], args[1]) }
        additionalConditions {
            precondition { nonzero(intInjection.fromRef(args[1]), "/") }
            precondition { overflow(quotient(intInjection.fromRef(args[0]), intInjection.fromRef(args[1])), "/") }
            quotientBounds(intInjection.fromRef(args[0]), intInjection.fromRef(args[1]), intInjection.fromRef(result))
        }
    }

    val RemIntInt = buildBinaryOperator {
        setName("remInts")
        setSignature(intIntToIntType)
        viperImplementation { Exp.Sub(args[0], Exp.Mul(quotient(args[0], args[1]), args[1]), pos, info) }
        additionalConditions {
            precondition { nonzero(intInjection.fromRef(args[1]), "%") }
            smallDividendRemainder(intInjection.fromRef(args[0]), intInjection.fromRef(args[1]), intInjection.fromRef(result))
        }
    }

    private val intIntToBooleanType
        get() = buildFunctionPretype {
            withParam { int() }
            withParam { int() }
            withReturnType { boolean() }
        }

    val LeIntInt = buildBinaryOperator {
        setName("leInts")
        setSignature(intIntToBooleanType)
        viperImplementation { Exp.LeCmp(args[0], args[1], pos, info) }
    }

    val LtIntInt = buildBinaryOperator {
        setName("ltInts")
        setSignature(intIntToBooleanType)
        viperImplementation { Exp.LtCmp(args[0], args[1], pos, info) }
    }

    val GeIntInt = buildBinaryOperator {
        setName("geInts")
        setSignature(intIntToBooleanType)
        viperImplementation { Exp.GeCmp(args[0], args[1], pos, info) }
    }

    val GtIntInt = buildBinaryOperator {
        setName("gtInts")
        setSignature(intIntToBooleanType)
        viperImplementation { Exp.GtCmp(args[0], args[1], pos, info) }
    }

    val NegInt = buildUnaryOperator {
        setName("negInt")
        withSignature {
            withParam { int() }
            withReturnType { int() }
        }
        viperImplementation { Exp.Minus(args[0], pos, info) }
        additionalConditions {
            precondition { overflow(Exp.Minus(intInjection.fromRef(args[0])), "unary -") }
        }
    }

    val Not = buildUnaryOperator {
        setName("notBool")
        withSignature {
            withParam { boolean() }
            withReturnType { boolean() }
        }
        viperImplementation { Exp.Not(args[0], pos, info) }
    }

    private val booleanBooleanToBooleanType
        get() = buildFunctionPretype {
            withParam { boolean() }
            withParam { boolean() }
            withReturnType { boolean() }
        }

    val And = buildBinaryOperator {
        setName("andBools")
        setSignature(booleanBooleanToBooleanType)
        viperImplementation { Exp.And(args[0], args[1], pos, info) }
    }

    val Or = buildBinaryOperator {
        setName("orBools")
        setSignature(booleanBooleanToBooleanType)
        viperImplementation { Exp.Or(args[0], args[1], pos, info) }
    }

    /**
     * Kotlin's infix `and` and `or` evaluate both operands, while Viper checks the right operand of `&&` and `||` only
     * when the left one does not decide the result. Their builtin forms compare the operands first, which makes Viper
     * check both. The domain functions behind [And] and [Or] already take both operands as arguments.
     */
    fun eagerAnd(left: ExpEmbedding, right: ExpEmbedding): BinaryOperatorExpEmbedding =
        And.withBuiltins(left, right, eagerBuiltin { l, r, pos, info -> Exp.And(Exp.EqCmp(l, r, pos, info), l, pos, info) })

    /** See [eagerAnd]. */
    fun eagerOr(left: ExpEmbedding, right: ExpEmbedding): BinaryOperatorExpEmbedding =
        Or.withBuiltins(left, right, eagerBuiltin { l, r, pos, info -> Exp.Or(Exp.NeCmp(l, r, pos, info), l, pos, info) })

    private fun eagerBuiltin(build: (Exp, Exp, Position, Info) -> Exp) = object : Applicable {
        override fun toFuncApp(args: List<Exp>, pos: Position, info: Info): Exp = build(args[0], args[1], pos, info)
    }

    val Xor = buildBinaryOperator {
        setName("xorBools")
        setSignature(booleanBooleanToBooleanType)
        viperImplementation { Exp.NeCmp(args[0], args[1], pos, info) }
    }

    val Implies = buildBinaryOperator {
        setName("impliesBools")
        setSignature(booleanBooleanToBooleanType)
        viperImplementation { Exp.Implies(args[0], args[1], pos, info) }
    }

    val SubCharChar = buildBinaryOperator {
        setName("subChars")
        withSignature {
            withParam { char() }
            withParam { char() }
            withReturnType { int() }
        }
        viperImplementation { Exp.Sub(args[0], args[1], pos, info) }
    }

    private val charIntToCharType = buildFunctionPretype {
        withParam { char() }
        withParam { int() }
        withReturnType { char() }
    }

    val AddCharInt = buildBinaryOperator {
        setName("addCharInt")
        setSignature(charIntToCharType)
        viperImplementation { Exp.Add(args[0], args[1], pos, info) }
        additionalConditions {
            precondition { overflow(Exp.Add(charInjection.fromRef(args[0]), intInjection.fromRef(args[1])), "+", char = true) }
        }
    }

    val SubCharInt = buildBinaryOperator {
        setName("subCharInt")
        setSignature(charIntToCharType)
        viperImplementation { Exp.Sub(args[0], args[1], pos, info) }
        additionalConditions {
            precondition { overflow(Exp.Sub(charInjection.fromRef(args[0]), intInjection.fromRef(args[1])), "-", char = true) }
        }
    }

    private val charCharToBooleanType = buildFunctionPretype {
        withParam { char() }
        withParam { char() }
        withReturnType { boolean() }
    }

    val GeCharChar = buildBinaryOperator {
        setName("geChars")
        setSignature(charCharToBooleanType)
        viperImplementation { Exp.GeCmp(args[0], args[1], pos, info) }
    }

    val GtCharChar = buildBinaryOperator {
        setName("gtChars")
        setSignature(charCharToBooleanType)
        viperImplementation { Exp.GtCmp(args[0], args[1], pos, info) }
    }

    val LeCharChar = buildBinaryOperator {
        setName("leChars")
        setSignature(charCharToBooleanType)
        viperImplementation { Exp.LeCmp(args[0], args[1], pos, info) }
    }

    val LtCharChar = buildBinaryOperator {
        setName("ltChars")
        setSignature(charCharToBooleanType)
        viperImplementation { Exp.LtCmp(args[0], args[1], pos, info) }
    }

    val StringLength = buildUnaryOperator {
        setName("stringLength")
        withSignature {
            withParam { string() }
            withReturnType { int() }
        }
        viperImplementation { Exp.SeqLength(args[0], pos, info) }
    }

    val StringGet = buildBinaryOperator {
        setName("stringGet")
        withSignature {
            withParam { string() }
            withParam { int() }
            withReturnType { char() }
        }
        viperImplementation { Exp.SeqIndex(args[0], args[1], pos, info) }
        additionalConditions {
            precondition {
                val index = intInjection.fromRef(args[1])
                listOf(
                    stringIndex(index ge 0.toExp(), KotlinCondition.StringBound.NEGATIVE),
                    stringIndex(index lt Exp.SeqLength(stringInjection.fromRef(args[0])), KotlinCondition.StringBound.NOT_BELOW_LENGTH),
                ).toConjunction()
            }
        }
    }

    val AddStringString = buildBinaryOperator {
        setName("addStrings")
        withSignature {
            withParam { string() }
            withParam { string() }
            withReturnType { string() }
        }
        viperImplementation { Exp.SeqAppend(args[0], args[1], pos, info) }
        normalReturnCondition { args -> Exp.Add(Exp.SeqLength(args[0]), Exp.SeqLength(args[1])) le Int.MAX_VALUE.toExp() }
    }

    val AddStringChar = buildBinaryOperator {
        setName("addStringChar")
        withSignature {
            withParam { string() }
            withParam { char() }
            withReturnType { string() }
        }
        viperImplementation { Exp.SeqAppend(args[0], Exp.ExplicitSeq(listOf(args[1])), pos, info) }
        normalReturnCondition { args -> Exp.SeqLength(args[0]) lt Int.MAX_VALUE.toExp() }
    }

    val IterationSequenceSize = buildUnaryOperator {
        setName("iterationSequenceSize")
        withSignature {
            withParam { iterationSequence() }
            withReturnType { int() }
        }
        viperImplementation { Exp.SeqLength(args[0], pos, info) }
    }

    val IterationSequenceTake = buildBinaryOperator {
        setName("iterationSequenceTake")
        withSignature {
            withParam { iterationSequence() }
            withParam { int() }
            withReturnType { iterationSequence() }
        }
        viperImplementation { Exp.SeqTake(args[0], clampedToLength(args[1], args[0]), pos, info) }
    }

    val IterationSequenceDrop = buildBinaryOperator {
        setName("iterationSequenceDrop")
        withSignature {
            withParam { iterationSequence() }
            withParam { int() }
            withReturnType { iterationSequence() }
        }
        viperImplementation { Exp.SeqDrop(args[0], clampedToLength(args[1], args[0]), pos, info) }
    }

    /** [count] clamped between zero and the length of [sequence]. */
    private fun clampedToLength(count: Exp, sequence: Exp): Exp {
        val length = Exp.SeqLength(sequence)
        return Exp.TernaryExp(
            Exp.LtCmp(count, 0.toExp()), 0.toExp(),
            Exp.TernaryExp(Exp.GtCmp(count, length), length, count),
        )
    }

    val IterationSequenceAppend = buildBinaryOperator {
        setName("iterationSequenceAppend")
        withSignature {
            withParam { iterationSequence() }
            withParam { iterationSequence() }
            withReturnType { iterationSequence() }
        }
        viperImplementation { Exp.SeqAppend(args[0], args[1], pos, info) }
        additionalConditions {
            precondition {
                overflow(Exp.Add(
                    Exp.SeqLength(iterationSequenceInjection.fromRef(args[0])),
                    Exp.SeqLength(iterationSequenceInjection.fromRef(args[1])),
                ), "IterationSequence.append")
            }
        }
    }

    val iterationSequenceTemplates
        get() = listOf(IterationSequenceSize, IterationSequenceTake, IterationSequenceDrop, IterationSequenceAppend)

    val UnionMultisets = buildBinaryOperator {
        setName("unionMultisets")
        withSignature {
            withParam { multiset() }
            withParam { multiset() }
            withReturnType { multiset() }
        }
        viperImplementation { Exp.MultisetUnion(args[0], args[1], pos, info) }
    }

    val MinusMultisets = buildBinaryOperator {
        setName("minusMultisets")
        withSignature {
            withParam { multiset() }
            withParam { multiset() }
            withReturnType { multiset() }
        }
        viperImplementation { Exp.MultisetMinus(args[0], args[1], pos, info) }
    }

    val MultisetCount = buildBinaryOperator {
        setName("multisetCount")
        withSignature {
            withParam { multiset() }
            withParam { int() }
            withReturnType { int() }
        }
        viperImplementation { Exp.MultisetCount(args[1], args[0], pos, info) }
        additionalConditions {
            precondition {
                overflow(Exp.MultisetCount(intInjection.fromRef(args[1]), multisetInjection.fromRef(args[0])), "Multiset.count")
            }
        }
    }

    val MultisetContains = buildBinaryOperator {
        setName("multisetContains")
        withSignature {
            withParam { multiset() }
            withParam { int() }
            withReturnType { boolean() }
        }
        viperImplementation { Exp.GtCmp(Exp.MultisetCount(args[1], args[0], pos, info), 0.toExp(), pos, info) }
    }

    val MultisetSize = buildUnaryOperator {
        setName("multisetSize")
        withSignature {
            withParam { multiset() }
            withReturnType { int() }
        }
        viperImplementation { Exp.MultisetSize(args[0], pos, info) }
        additionalConditions {
            precondition { overflow(Exp.MultisetSize(multisetInjection.fromRef(args[0])), "Multiset.size") }
        }
    }

    /** Declared only in programs that use `Multiset`: their signatures need its injection. */
    val multisetTemplates
        get() = listOf(UnionMultisets, MinusMultisets, MultisetCount, MultisetContains, MultisetSize)

    val allTemplates
        get() = listOf(
            AddIntInt, SubIntInt, MulIntInt, DivIntInt, RemIntInt, NegInt, CompareIntInt,
            WrappingAddIntInt, WrappingSubIntInt, WrappingMulIntInt,
            LeIntInt, GeIntInt, LtIntInt, GtIntInt,
            Not, And, Or, Implies, Xor,
            AddCharInt, SubCharChar, SubCharInt,
            LeCharChar, GeCharChar, LtCharChar, GtCharChar,
            StringLength, StringGet, AddStringString, AddStringChar,
        )
}
