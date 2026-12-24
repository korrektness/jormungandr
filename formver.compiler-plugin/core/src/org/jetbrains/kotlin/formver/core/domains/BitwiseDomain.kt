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
 * Total functions of two integers. An operation equals the value of the first of its cases that applies, and otherwise a
 * fallback whose value the solver expands only once it has excluded the cases. A left shift equals the value that its
 * definition gives, and the domain also states an upper bound for it that follows from that value. [counts] adds the
 * functions that count bits.
 */
class BitwiseDomain(definitions: List<Definition>, shifts: List<LeftShift>, counts: BitCountFacts?) : BuiltinDomain(domainName) {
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

    /** A left shift: [value] of the operand and the distance, which is at most [bound] of the distance. */
    data class LeftShift(val function: DomainFunc, val value: (Exp, Exp) -> Exp, val bound: (Exp) -> Exp)

    companion object {
        private val domainName = DomainName("Bitwise")
        private val a = domainVar("a", Type.Int)
        private val b = domainVar("b", Type.Int)

        fun function(name: String, result: Type) = function(name, result, a, b)

        fun function(name: String, result: Type, vararg parameters: Var) = DomainFunc(
            QualifiedDomainFuncName(domainName, UnqualifiedDomainFuncName(name)),
            domainName, parameters.map { it.decl() }, emptyList(), result, false,
        )
    }

    override val typeVars: List<Type.TypeVar> = emptyList()
    override val functions: List<DomainFunc> = definitions.flatMap {
        listOf(it.operation.value, it.operation.fallback, it.operation.excluded)
    } + shifts.map { it.function } + counts?.functions.orEmpty()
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
                (value eq shift.value(a, b)) and (value le shift.bound(b))
            }
        }
        counts?.addTo(this)
    }

    private fun List<Pair<Exp, Exp>>.select(otherwise: Exp): Exp =
        foldRight(otherwise) { (condition, value), rest -> Exp.TernaryExp(condition, value, rest) }
}
