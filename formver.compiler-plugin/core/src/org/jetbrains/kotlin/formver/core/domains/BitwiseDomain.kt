/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.domains

import org.jetbrains.kotlin.formver.core.names.DomainName
import org.jetbrains.kotlin.formver.core.names.QualifiedDomainFuncName
import org.jetbrains.kotlin.formver.core.names.UnqualifiedDomainFuncName
import org.jetbrains.kotlin.formver.viper.ast.*
import org.jetbrains.kotlin.formver.viper.ast.Exp.Companion.toConjunction

/**
 * Total functions of integers. An operation equals the value of the first of its cases that applies, and otherwise a
 * fallback whose value the solver expands only once it has excluded the cases. A left shift equals the value that its
 * definition gives, and the domain also states an upper bound for it that follows from that value. [leadingZeros]
 * and [counts] add the functions that count bits.
 */
class BitwiseDomain(
    definitions: List<Definition>, shifts: List<LeftShift>, shiftedOnes: List<ShiftedOne>, leadingZeros: List<LeadingZeros>, counts: BitCountFacts?,
) : BuiltinDomain(domainName) {
    /** The functions that define the operation [name]: [value], its [fallback], and [excluded], which holds everywhere. */
    class Operation(name: String) {
        val value: DomainFunc = function(name, Type.Int)
        val fallback: DomainFunc = function("${name}Fallback", Type.Int)
        val excluded: DomainFunc = function("${name}Excluded", Type.Bool)
    }

    /**
     * [cases] gives the conditions and values of the cases of [operation], and [fallback] the value of its fallback. A null
     * [fallback] leaves the value outside the cases unspecified.
     */
    data class Definition(
        val operation: Operation, val cases: (Exp, Exp) -> List<Pair<Exp, Exp>>, val fallback: ((Exp, Exp) -> Exp)?,
    )

    /**
     * A left shift: [value] of the operand and the distance, which is at most [bound] of the distance. With [omitsOne], the
     * axiom says nothing about the operand 1, whose shifts [BitCountFacts] describes without a split on the distance.
     */
    data class LeftShift(val function: DomainFunc, val value: (Exp, Exp) -> Exp, val bound: (Exp) -> Exp, val omitsOne: Boolean)

    /**
     * The value of the `Int` operation [function] on x and the single bit `1 shl d`, given by [shift]: [above] when x is
     * non-negative and the bit is over all bits of x, and [signExtended] when x is negative and the bit is one of its leading
     * ones. A null [signExtended] leaves the second case out.
     */
    data class ShiftedOne(
        val function: DomainFunc, val shift: DomainFunc, val above: (Exp, Exp) -> Exp, val signExtended: ((Exp, Exp) -> Exp)?,
    )

    /**
     * The number n of leading zeros of a value of [bits] bits: [bits] for zero, 0 for a negative value, and otherwise the n
     * with `2^(bits-1-n) <= value < 2^(bits-n)`. It is unspecified for other integers. [pow2] gives the powers of two as
     * literals.
     */
    data class LeadingZeros(val function: DomainFunc, val bits: Int, val pow2: (Int) -> Exp)

    companion object {
        private val domainName = DomainName("Bitwise")
        private val a = domainVar("a", Type.Int)
        private val b = domainVar("b", Type.Int)

        fun function(name: String, result: Type) = function(name, result, a, b)

        fun unaryFunction(name: String) = function(name, Type.Int, a)

        fun function(name: String, result: Type, vararg parameters: Var) = DomainFunc(
            QualifiedDomainFuncName(domainName, UnqualifiedDomainFuncName(name)),
            domainName, parameters.map { it.decl() }, emptyList(), result, false,
        )
    }

    override val typeVars: List<Type.TypeVar> = emptyList()
    override val functions: List<DomainFunc> = definitions.flatMap {
        listOf(it.operation.value, it.operation.fallback, it.operation.excluded)
    } + shifts.map { it.function } + leadingZeros.map { it.function } + counts?.functions.orEmpty()
    override val axioms: List<DomainAxiom> = AxiomListBuilder.build(this) {
        for ((index, definition) in definitions.withIndex()) {
            val operation = definition.operation
            axiom("cases$index") {
                Exp.forall(a, b) { a, b ->
                    val cases = definition.cases(a, b)
                    val value = simpleTrigger { operation.value(a, b) }
                    (value eq cases.select(operation.fallback(a, b))) and
                        cases.map { (condition, _) -> condition to Exp.BoolLit(true) }.select(operation.excluded(a, b))
                }
            }
            definition.fallback?.let { fallbackValue ->
                axiom("fallback$index") {
                    Exp.forall(a, b) { a, b ->
                        val fallback = simpleTrigger { operation.fallback(a, b) }
                        operation.excluded(a, b) implies (fallback eq fallbackValue(a, b))
                    }
                }
            }
        }
        for ((index, shift) in shifts.withIndex()) axiom("leftShift$index") {
            Exp.forall(a, b) { a, b ->
                val value = simpleTrigger { shift.function(a, b) }
                val definition = (value eq shift.value(a, b)) and (value le shift.bound(b))
                if (shift.omitsOne) (a ne 1.toExp()) implies definition else definition
            }
        }
        for ((index, operation) in shiftedOnes.withIndex()) {
            axiom("shiftedOneRight$index") { shiftedOne(operation) { x, bit -> operation.function(x, bit) } }
            axiom("shiftedOneLeft$index") { shiftedOne(operation) { x, bit -> operation.function(bit, x) } }
        }
        for ((index, zeros) in leadingZeros.withIndex()) axiom("leadingZeros$index") {
            Exp.forall(a) { a ->
                val count = simpleTrigger { zeros.function(a) }
                val limit = zeros.pow2(zeros.bits - 1)
                assumption { (Exp.Minus(limit) le a) and (a lt limit) }
                val positions = (1 until zeros.bits).map { n ->
                    (count eq n.toExp()) implies ((zeros.pow2(zeros.bits - 1 - n) le a) and (a lt zeros.pow2(zeros.bits - n)))
                }
                (0.toExp() le count) and (count le zeros.bits.toExp()) and ((count eq 0.toExp()) eq (a lt 0.toExp())) and
                    ((count eq zeros.bits.toExp()) eq (a eq 0.toExp())) and positions.toConjunction()
            }
        }
        counts?.addTo(this)
    }

    private fun shiftedOne(operation: ShiftedOne, apply: (Exp, Exp) -> Exp): Exp = Exp.forall(a, b) { x, distance ->
        val zero = 0.toExp()
        val bit = operation.shift(1.toExp(), distance)
        val value = simpleTrigger { apply(x, bit) }
        assumption { IntegerBounds.int(x) }
        val above = ((zero le x) and ((bit lt zero) or (x lt bit))) implies (value eq operation.above(x, bit))
        val signExtended = operation.signExtended?.let {
            ((x lt zero) and ((bit lt zero) or (Exp.Minus(bit) le x))) implies (value eq it(x, bit))
        }
        listOfNotNull(above, signExtended).toConjunction()
    }

    private fun List<Pair<Exp, Exp>>.select(otherwise: Exp): Exp =
        foldRight(otherwise) { (condition, value), rest -> Exp.TernaryExp(condition, value, rest) }
}
