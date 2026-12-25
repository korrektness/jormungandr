/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.domains

import org.jetbrains.kotlin.formver.viper.ast.*
import org.jetbrains.kotlin.formver.viper.ast.Exp.Companion.toConjunction

/**
 * Axioms of [BitwiseDomain] about `Int.countOneBits` and `Int.takeLowestOneBit`, and about how the operations [and], [or],
 * [xor] and [shiftLeft] on `Int` affect them. An operation that the program does not use is null, and the axioms leave it
 * out. Each axiom holds for all 32-bit two's-complement values of its variables, and assumes that they are in that range.
 *
 * [count] is the number of set bits and [lowest] the lowest set bit. [meets] says that two values have a common set bit, and
 * [contains] that the first has every set bit of the second. These two relate values without a term for their `and`, whose
 * definition is expensive to instantiate.
 */
class BitCountFacts(
    private val and: DomainFunc?, private val or: DomainFunc?, private val xor: DomainFunc?, private val shiftLeft: DomainFunc?,
    private val usesLowest: Boolean,
) {
    companion object {
        private val x = domainVar("x", Type.Int)
        private val y = domainVar("y", Type.Int)
        private val m = domainVar("m", Type.Int)

        val count: DomainFunc = BitwiseDomain.function("countOneBitsIntValue", Type.Int, x)
        val lowest: DomainFunc = BitwiseDomain.function("takeLowestOneBitIntValue", Type.Int, x)
        val meets: DomainFunc = BitwiseDomain.function("meetsInt", Type.Bool, x, y)
        val contains: DomainFunc = BitwiseDomain.function("containsInt", Type.Bool, x, y)

        private fun nonNegative(value: Exp): Exp = value ge 0.toExp()

        private fun isBit(value: Exp): Exp = count(value) eq 1.toExp()

        /** [mask] is `bit - 1`, where the subtraction wraps. */
        private fun isMaskBelow(mask: Exp, bit: Exp): Exp =
            (bit eq mask + 1.toExp()) or ((mask eq Int.MAX_VALUE.toExp()) and (bit eq Int.MIN_VALUE.toExp()))
    }

    val functions: List<DomainFunc> = listOfNotNull(count, meets, contains, lowest.takeIf { usesLowest })

    internal fun addTo(axioms: AxiomListBuilder) = with(axioms) {
        axiom("countPowersOfTwo") { (0 until Int.SIZE_BITS).map { isBit((1 shl it).toExp()) }.toConjunction() }
        fact("countRange", x) { (x) ->
            val count = simpleTrigger { count(x) }
            (0.toExp() le count) and (count le Int.SIZE_BITS.toExp()) and ((count eq 0.toExp()) eq (x eq 0.toExp()))
        }
        fact("bitMeets", x, m) { (x, m) -> isBit(m) implies (simpleTrigger { meets(x, m) } eq contains(x, m)) }
        and?.let { andFacts(it) }
        or?.let { orFacts(it) }
        xor?.let { xorFacts(it) }
        shiftLeft?.let { shift -> fact("countShiftedOne", x) { (x) -> isBit(simpleTrigger { shift(1.toExp(), x) }) } }
        if (usesLowest) lowestFacts()
    }

    private fun AxiomListBuilder.andFacts(and: DomainFunc) {
        commutes("andCommutes", and)
        fact("and", x, y) { (x, y) ->
            val value = simpleTrigger { and(x, y) }
            listOf(
                IntegerBounds.int(value),
                meets(x, y) eq (value ne 0.toExp()), meets(y, x) eq (value ne 0.toExp()),
                contains(x, y) eq (value eq y), contains(y, x) eq (value eq x),
                (x eq y) implies (value eq x),
                nonNegative(x) implies (nonNegative(value) and (value le x)),
                nonNegative(y) implies (nonNegative(value) and (value le y)),
                (!nonNegative(x) and !nonNegative(y)) implies !nonNegative(value),
            ).toConjunction()
        }
        fact("countAnd", x, y) { (x, y) ->
            val value = simpleTrigger { count(and(x, y)) }
            (value le count(x)) and (value le count(y))
        }
        fact("countAndBelow", x, y, m) { (x, y, m) ->
            compoundTrigger { subTrigger { count(and(x, y)) }; subTrigger { meets(x, m) } }
            (isBit(m) and isMaskBelow(y, m) and meets(x, m)) implies (count(and(x, y)) lt count(x))
        }
        fact("countBelowAnd", x, y, m) { (x, y, m) ->
            compoundTrigger { subTrigger { count(and(y, x)) }; subTrigger { meets(x, m) } }
            (isBit(m) and isMaskBelow(y, m) and meets(x, m)) implies (count(and(y, x)) lt count(x))
        }
        fact("andMeetsBit", x, y, m) { (x, y, m) ->
            isBit(m) implies (simpleTrigger { meets(and(x, y), m) } eq (meets(x, m) and meets(y, m)))
        }
    }

    private fun AxiomListBuilder.orFacts(or: DomainFunc) {
        commutes("orCommutes", or)
        fact("or", x, y) { (x, y) ->
            val value = simpleTrigger { or(x, y) }
            listOf(
                IntegerBounds.int(value),
                (nonNegative(x) and nonNegative(y)) implies ((x le value) and (y le value) and (value le x + y)),
                (nonNegative(x) and nonNegative(y)) eq nonNegative(value),
            ).toConjunction()
        }
        fact("countOr", x, y) { (x, y) ->
            val value = simpleTrigger { count(or(x, y)) }
            ((isBit(y) and !meets(x, y)) implies (value eq count(x) + 1.toExp())) and
                ((isBit(x) and !meets(y, x)) implies (value eq count(y) + 1.toExp()))
        }
        fact("orMeets", x, y, m) { (x, y, m) -> simpleTrigger { meets(or(x, y), m) } eq (meets(x, m) or meets(y, m)) }
        fact("containsOr", x, y, m) { (x, y, m) ->
            (contains(x, y) and contains(x, m)) implies simpleTrigger { contains(x, or(y, m)) }
        }
    }

    private fun AxiomListBuilder.xorFacts(xor: DomainFunc) {
        commutes("xorCommutes", xor)
        fact("xor", x, y) { (x, y) ->
            val value = simpleTrigger { xor(x, y) }
            listOf(
                IntegerBounds.int(value),
                (nonNegative(x) and nonNegative(y)) implies (value le x + y),
                (nonNegative(x) eq nonNegative(y)) eq nonNegative(value),
            ).toConjunction()
        }
        fact("countXor", x, y) { (x, y) ->
            val value = simpleTrigger { count(xor(x, y)) }
            ((isBit(y) and meets(x, y)) implies (value eq count(x) - 1.toExp())) and
                ((isBit(x) and meets(y, x)) implies (value eq count(y) - 1.toExp()))
        }
        fact("containsXor", x, y, m) { (x, y, m) ->
            (contains(x, y) and (contains(y, m) or contains(x, m))) implies simpleTrigger { contains(x, xor(y, m)) }
        }
    }

    private fun AxiomListBuilder.commutes(name: String, operation: DomainFunc) = fact(name, x, y) { (x, y) ->
        compoundTrigger { subTrigger { operation(x, y) }; subTrigger { operation(y, x) } }
        operation(x, y) eq operation(y, x)
    }

    private fun AxiomListBuilder.lowestFacts() {
        fact("lowest", x) { (x) ->
            val bit = simpleTrigger { lowest(x) }
            listOf(
                IntegerBounds.int(bit), (bit eq 0.toExp()) eq (x eq 0.toExp()),
                (x ne 0.toExp()) implies (isBit(bit) and meets(x, bit) and contains(x, bit)),
            ).toConjunction()
        }
        fact("belowLowest", x, y) { (x, y) ->
            compoundTrigger { subTrigger { lowest(x) }; subTrigger { meets(x, y) } }
            ((x ne 0.toExp()) and isMaskBelow(y, lowest(x))) implies !meets(x, y)
        }
    }

    /** An axiom that states [body] for values of [variables] in the range of `Int`. */
    private fun AxiomListBuilder.fact(name: String, vararg variables: Var, body: Exp.ForallBuilder.(List<Exp>) -> Exp) = axiom(name) {
        val values = variables.map { it.use() }
        val builder = Exp.ForallBuilder(variables.map { it.decl() })
        builder.assumption { values.map { IntegerBounds.int(it) }.toConjunction() }
        builder.toForallExp(builder.body(values))
    }
}
