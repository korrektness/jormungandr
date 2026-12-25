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
 *
 * A *mask below* a single bit m is `m - 1`, which has the bits under m and is non-negative also for `Int.MIN_VALUE`, where the
 * subtraction wraps. A single bit is therefore under another in unsigned order exactly when its mask is less. [lowMask] is the
 * mask below `1 shl d`, and [isMask] holds for the masks below single bits. [rank] is the number of bits that a value and a mask
 * have in common, which is the index of m's entry in an array with one entry for each set bit. [isDistance] holds everywhere; it
 * marks the distances d for which the program uses `1 shl d` or its mask, so that the facts about them leave out the literals
 * whose masks an axiom lists.
 */
class BitCountFacts(
    private val and: DomainFunc?, private val or: DomainFunc?, private val xor: DomainFunc?, private val shiftLeft: DomainFunc?,
    private val usesLowest: Boolean,
) {
    companion object {
        private val x = domainVar("x", Type.Int)
        private val y = domainVar("y", Type.Int)
        private val z = domainVar("z", Type.Int)
        private val m = domainVar("m", Type.Int)

        val count: DomainFunc = BitwiseDomain.function("countOneBitsIntValue", Type.Int, x)
        val lowest: DomainFunc = BitwiseDomain.function("takeLowestOneBitIntValue", Type.Int, x)
        val meets: DomainFunc = BitwiseDomain.function("meetsInt", Type.Bool, x, y)
        val contains: DomainFunc = BitwiseDomain.function("containsInt", Type.Bool, x, y)

        val lowMask: DomainFunc = BitwiseDomain.function("lowMaskIntValue", Type.Int, x)
        private val isDistance: DomainFunc = BitwiseDomain.function("isDistanceInt", Type.Bool, x)
        val isMask: DomainFunc = BitwiseDomain.function("isMaskInt", Type.Bool, x)
        val rank: DomainFunc = BitwiseDomain.function("rankInt", Type.Int, x, y)

        private const val LAST_BIT = Int.SIZE_BITS - 1

        private fun nonNegative(value: Exp): Exp = value ge 0.toExp()

        private fun isBit(value: Exp): Exp = count(value) eq 1.toExp()

        /** 1 if the single bit [bit] is in [mask], and otherwise 0. */
        private fun bitIn(bit: Exp, mask: Exp): Exp = oneIf((0.toExp() lt bit) and (bit le mask))

        private fun oneIf(condition: Exp): Exp = Exp.TernaryExp(condition, 1.toExp(), 0.toExp())

        /** [mask] is `bit - 1`, where the subtraction wraps. */
        private fun isMaskBelow(mask: Exp, bit: Exp): Exp =
            (bit eq mask + 1.toExp()) or ((mask eq Int.MAX_VALUE.toExp()) and (bit eq Int.MIN_VALUE.toExp()))
    }

    val functions: List<DomainFunc> = listOfNotNull(count, meets, contains, lowMask, isDistance, isMask, rank, lowest.takeIf { usesLowest })

    internal fun addTo(axioms: AxiomListBuilder) = with(axioms) {
        axiom("countPowersOfTwo") { (0 until Int.SIZE_BITS).map { isBit((1 shl it).toExp()) }.toConjunction() }
        fact("countRange", x) { (x) ->
            val count = simpleTrigger { count(x) }
            (0.toExp() le count) and (count le Int.SIZE_BITS.toExp()) and ((count eq 0.toExp()) eq (x eq 0.toExp())) and
                ((isBit(x) and !nonNegative(x)) implies (x eq Int.MIN_VALUE.toExp()))
        }
        fact("bitMeets", x, m) { (x, m) -> isBit(m) implies (simpleTrigger { meets(x, m) } eq contains(x, m)) }
        bitFacts()
        rankFacts()
        and?.let { andFacts(it) }
        or?.let { orFacts(it) }
        xor?.let { xorFacts(it) }
        shiftLeft?.let { shift ->
            fact("countShiftedOne", x) { (x) ->
                val bit = simpleTrigger { shift(1.toExp(), x) }
                IntegerBounds.int(bit) and isDistance(x) and isBit(bit) and isMaskBelow(lowMask(x), bit)
            }
        }
        if (usesLowest) lowestFacts()
    }

    private fun AxiomListBuilder.bitFacts() {
        fact("bitsMeet", x, m) { (x, m) -> (isBit(x) and isBit(m)) implies (simpleTrigger { meets(x, m) } eq (x eq m)) }
        fact("meetsBeyond", x, m) { (x, m) ->
            val meets = simpleTrigger { meets(x, m) }
            isBit(m) implies (((nonNegative(x) and (x lt m)) implies !meets) and
                ((!nonNegative(x) and (Exp.Minus(m) le x)) implies meets))
        }
        fact("meetsSign", x, m) { (x, m) ->
            (m eq Int.MIN_VALUE.toExp()) implies (simpleTrigger { meets(x, m) } eq !nonNegative(x))
        }
        for (i in 0 until LAST_BIT) fact("meetsBit$i", x) { (x) ->
            val bit = 1 shl i
            simpleTrigger { meets(x, bit.toExp()) } eq (Exp.Mod(x, Exp.IntLit(2L * bit)) ge bit.toExp())
        }
        fact("isMask", x) { (x) ->
            simpleTrigger { isMask(x) } eq (isBit(x + 1.toExp()) or (x eq Int.MAX_VALUE.toExp()))
        }
        fact("lowMask", x) { (x) ->
            simpleTrigger { isDistance(x) }
            val mask = lowMask(x)
            val distance = Exp.Mod(x, Int.SIZE_BITS.toExp())
            isMask(mask) and (0.toExp() le mask) and ((mask le (Int.MAX_VALUE / 2).toExp()) or (mask eq Int.MAX_VALUE.toExp())) and
                ((mask eq Int.MAX_VALUE.toExp()) eq (distance eq LAST_BIT.toExp())) and ((x ne distance) implies (mask eq lowMask(distance)))
        }
        axiom("lowMaskValues") { (0..LAST_BIT).map { lowMask(it.toExp()) eq Exp.IntLit((1L shl it) - 1) }.toConjunction() }
        fact("lowMaskOrder", x, y) { (x, y) ->
            compoundTrigger { subTrigger { isDistance(x) }; subTrigger { isDistance(y) } }
            val next = lowMask(x) + lowMask(x) + 1.toExp()
            ((0.toExp() le x) and (x lt y) and (y le LAST_BIT.toExp())) implies
                ((0.toExp() le lowMask(x)) and (next le lowMask(y)) and ((y eq x + 1.toExp()) implies (lowMask(y) eq next)))
        }
    }

    private fun AxiomListBuilder.rankFacts() {
        fact("rankOrder", x, y, z) { (x, y, z) ->
            compoundTrigger { subTrigger { rank(x, y) }; subTrigger { rank(x, z) } }
            val after = rank(x, y) + oneIf(meets(x, y + 1.toExp()))
            (isMask(y) and isMask(z) and (y lt z)) implies
                ((after le rank(x, z)) and ((z eq y + y + 1.toExp()) implies (after eq rank(x, z))))
        }
        fact("rankAtMostCount", x, y) { (x, y) ->
            val rank = simpleTrigger { rank(x, y) }
            val bitAbove = Exp.TernaryExp(y eq Int.MAX_VALUE.toExp(), Int.MIN_VALUE.toExp(), y + 1.toExp())
            isMask(y) implies (rank + oneIf(meets(x, bitAbove)) le count(x))
        }
        fact("rankOfBit", x, y) { (x, y) ->
            (isBit(x) and isMask(y)) implies (simpleTrigger { rank(x, y) } eq bitIn(x, y))
        }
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
        fact("countAndDistance", x, y) { (x, y) ->
            simpleTrigger { count(and(x, lowMask(y))) }
            isDistance(y)
        }
        fact("countAndMask", x, y) { (x, y) ->
            val value = simpleTrigger { count(and(x, y)) }
            (isMask(y) implies (value eq rank(x, y))) and (isMask(x) implies (value eq rank(y, x)))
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
                (isBit(y) and !meets(x, y)) implies (value eq x + y),
                (isBit(x) and !meets(y, x)) implies (value eq x + y),
            ).toConjunction()
        }
        fact("countOr", x, y) { (x, y) ->
            val value = simpleTrigger { count(or(x, y)) }
            ((isBit(y) and !meets(x, y)) implies (value eq count(x) + 1.toExp())) and
                ((isBit(x) and !meets(y, x)) implies (value eq count(y) + 1.toExp()))
        }
        fact("rankOr", x, m, y) { (x, m, y) ->
            val value = simpleTrigger { rank(or(x, m), y) }
            isMask(y) implies (((isBit(m) and !meets(x, m)) implies (value eq rank(x, y) + bitIn(m, y))) and
                ((isBit(x) and !meets(m, x)) implies (value eq rank(m, y) + bitIn(x, y))))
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
                isBit(y) implies (value eq Exp.TernaryExp(meets(x, y), x - y, x + y)),
                isBit(x) implies (value eq Exp.TernaryExp(meets(y, x), y - x, x + y)),
            ).toConjunction()
        }
        fact("countXor", x, y) { (x, y) ->
            val value = simpleTrigger { count(xor(x, y)) }
            ((isBit(y) and meets(x, y)) implies (value eq count(x) - 1.toExp())) and
                ((isBit(x) and meets(y, x)) implies (value eq count(y) - 1.toExp()))
        }
        fact("rankXor", x, m, y) { (x, m, y) ->
            val value = simpleTrigger { rank(xor(x, m), y) }
            isMask(y) implies (((isBit(m) and meets(x, m)) implies (value eq rank(x, y) - bitIn(m, y))) and
                ((isBit(x) and meets(m, x)) implies (value eq rank(m, y) - bitIn(x, y))))
        }
        fact("xorMeets", x, y, m) { (x, y, m) ->
            isBit(m) implies (simpleTrigger { meets(xor(x, y), m) } eq (meets(x, m) ne meets(y, m)))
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
