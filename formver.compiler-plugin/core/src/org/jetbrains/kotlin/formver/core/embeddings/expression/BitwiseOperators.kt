/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.expression

import org.jetbrains.kotlin.formver.core.domains.BitCountFacts
import org.jetbrains.kotlin.formver.core.domains.BitwiseDomain
import org.jetbrains.kotlin.formver.core.domains.FunctionBuilder
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain
import org.jetbrains.kotlin.formver.core.linearization.subExps
import org.jetbrains.kotlin.formver.core.names.BitwiseOperandName
import org.jetbrains.kotlin.formver.core.names.DomainAssociatedFuncName
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.*
import org.jetbrains.kotlin.formver.viper.ast.Function
import org.jetbrains.kotlin.formver.plugin.WrappingLongArithmetic
import org.jetbrains.kotlin.formver.plugin.WrappingNarrowing

/**
 * Kotlin's `and`, `or`, `xor`, `inv`, `shl`, `shr`, `ushr` and `countLeadingZeroBits` on `Int` and `Long`, and
 * `countOneBits` and `takeLowestOneBit` on `Int`, as two's-complement operations on Viper's mathematical integers.
 *
 * The encoding stays in integer arithmetic: converting between integers and bit-vectors (`int2bv`, `bv2nat`) makes
 * Z3 time out on small byte-codec proofs. A literal operand or shift distance becomes division and remainder by
 * constant powers of two. Other operands go through [functions], whose definitions decide an operand of 0 or -1, and
 * operands that occupy disjoint bit ranges, before they sum the result bit by bit; [domain] says when they have no sum.
 * A decided case does not pay for the bitwise sum. The conditions for an operand of 0 or -1 are negated comparisons: Z3
 * first tries an undecided comparison as false, so a query that does not depend on the result meets one of these cases
 * before the sum, whose arithmetic can use up the query's limit. The definitions are axioms of [BitwiseDomain], which
 * Silicon does not check: checking the nested cases of [Operation.And] as a function body takes it many seconds. Calling
 * them through a function keeps them out of a proof about a branch that does not evaluate the operation.
 */
object BitwiseOperators {
    private const val LONG_SIGN_BIT = Long.SIZE_BITS - 1
    private const val BELOW_MINUS_ONE = -2L

    enum class Width(val bits: Int) {
        Int(kotlin.Int.SIZE_BITS), Long(kotlin.Long.SIZE_BITS);

        val modulus get() = pow2(bits)
        val signBit get() = pow2(bits - 1)
        val pretype get() = if (this == Int) IntegerKind.Int.pretype else IntegerKind.Long.pretype

        /** The literal's value as this width's two's-complement number. */
        @WrappingNarrowing
        fun normalize(value: kotlin.Long): kotlin.Long = if (this == Int) value.toInt().toLong() else value
    }

    enum class Operation { And, Or, Xor }
    enum class Shift { Left, Right, UnsignedRight }

    /** `2^k` for `0 <= k <= 64`; Viper literals hold host `Long`s, so the two largest are computed. */
    fun pow2(k: Int): Exp = when {
        k < LONG_SIGN_BIT -> Exp.IntLit(1L shl k)
        k == LONG_SIGN_BIT -> Exp.Minus(Exp.IntLit(Long.MIN_VALUE))
        else -> Exp.Mul(Exp.IntLit(2), pow2(LONG_SIGN_BIT))
    }

    private fun Exp.constant(): Long? = when (this) {
        is Exp.IntLit -> value
        is Exp.Minus -> (arg as? Exp.IntLit)?.value?.takeIf { it != Long.MIN_VALUE }?.let { -it }
        is Exp.WithInfo -> inner.constant()
        else -> null
    }

    private fun lit(value: Long): Exp =
        if (value == Long.MIN_VALUE) Exp.IntLit(value) else if (value < 0) Exp.Minus(Exp.IntLit(-value)) else Exp.IntLit(value)

    /** Binds a compound [value] so that [body] may mention it several times without copying it. */
    private fun bind(value: Exp, body: (Exp) -> Exp): Exp = bind(listOf(value)) { (bound) -> body(bound) }

    /** Binds each compound value of [values], which must not mention one another. */
    private fun bind(values: List<Exp>, body: (List<Exp>) -> Exp): Exp {
        // Viper rejects a binder that shadows another, so a binder is named by its nesting depth.
        val depth = values.maxOf { it.bindingDepth() }
        val variables = values.mapIndexed { i, value ->
            if (value.isAtomic()) null else Var(BitwiseOperandName(depth + 1 + i), Type.Int)
        }
        val bound = body(values.zip(variables) { value, variable -> variable?.use() ?: value })
        return values.zip(variables).foldRight(bound) { (value, variable), rest ->
            if (variable == null) rest else Exp.LetBinding(variable.decl(), value, rest)
        }
    }

    /** A variable, a literal, or an unboxed variable: cheap to repeat. */
    private fun Exp.isAtomic(): Boolean = this is Exp.LocalVar || constant() != null ||
            this is Exp.DomainFuncApp && args.size == 1 && args.single() is Exp.LocalVar

    private fun Exp.bindingDepth(): Int {
        val own = ((this as? Exp.LetBinding)?.variable?.name as? BitwiseOperandName)?.n ?: 0
        return maxOf(own, subExps().maxOfOrNull { it.bindingDepth() } ?: 0)
    }

    /** The value in `[-2^(bits-1), 2^(bits-1))` congruent to [value] modulo `2^bits`. */
    private fun wrap(width: Width, value: Exp): Exp = bind(Exp.Mod(value, width.modulus)) { u -> width.signed(u) }

    /** The signed value of the pattern that [unsigned] reads as non-negative. */
    private fun Width.signed(unsigned: Exp): Exp = Exp.TernaryExp(unsigned ge signBit, Exp.Sub(unsigned, modulus), unsigned)

    /** Some bit of [bits] lies in the top [s] bits of this width, so `x shl s` loses it. */
    private fun Width.shiftsOutBits(bits: Long, s: Int): Boolean = bits ushr (this.bits - s) != 0L

    /** Bit `this.bits - 1 - s` of [bits], which `x shl s` moves into the sign position, is clear. */
    private fun Width.shiftedSignClear(bits: Long, s: Int): Boolean = (bits shl s) ushr (this.bits - 1) and 1L == 0L

    /**
     * `x shl s`; the remainder is left out when no possibly set bit is shifted out.
     */
    private fun leftShift(width: Width, x: Exp, s: Int): Exp {
        val product = Exp.Mul(x, pow2(s))
        val bits = width.possibleBits(x)
        return when {
            width.shiftsOutBits(bits, s) -> wrap(width, product)
            width.shiftedSignClear(bits, s) -> product
            else -> bind(product) { p -> width.signed(p) }
        }
    }

    private fun fold(width: Width, operation: Operation, a: Long, b: Long): Long = width.normalize(
        when (operation) {
            Operation.And -> a and b
            Operation.Or -> a or b
            Operation.Xor -> a xor b
        }
    )

    /** `x and mask`: each maximal run of ones `[lo, hi)` in a non-negative mask selects `x mod 2^hi - x mod 2^lo`. */
    @WrappingLongArithmetic
    private fun andConstant(width: Width, x: Exp, mask: Long): Exp = when {
        mask == 0L -> Exp.IntLit(0)
        mask == -1L -> x
        // Two's complement: `x and m == x - (x and m.inv())`, and `m.inv()` is non-negative.
        mask < 0 -> bind(x) { v -> Exp.Sub(v, andConstant(width, v, mask.inv())) }
        mask and (mask + 1) == 0L ->
            if (width.possibleBits(x) and mask.inv() == 0L) x else Exp.Mod(x, pow2(Long.SIZE_BITS - mask.countLeadingZeroBits()))
        else -> bind(x) { v ->
            runs(mask).map { (lo, hi) ->
                if (lo == 0) Exp.Mod(v, pow2(hi)) else Exp.Sub(Exp.Mod(v, pow2(hi)), Exp.Mod(v, pow2(lo)))
            }.reduce<Exp, Exp> { sum, term -> Exp.Add(sum, term) }
        }
    }

    private fun runs(mask: Long): List<Pair<Int, Int>> = buildList {
        var bit = 0
        while (bit < LONG_SIGN_BIT) {
            if (mask shr bit and 1L == 0L) { bit++; continue }
            val lo = bit
            while (bit < LONG_SIGN_BIT && mask shr bit and 1L == 1L) bit++
            add(lo to bit)
        }
    }

    private fun withConstant(width: Width, operation: Operation, x: Exp, m: Long): Exp = when (operation) {
        Operation.And -> andConstant(width, x, m)
        // Over the integers, `x + m == (x or m) + (x and m) == (x xor m) + 2 * (x and m)`.
        Operation.Or -> when (m) {
            0L -> x
            -1L -> lit(-1)
            else -> bind(x) { v -> Exp.Sub(Exp.Add(v, lit(m)), andConstant(width, v, m)) }
        }
        Operation.Xor -> when (m) {
            0L -> x
            -1L -> Exp.Sub(Exp.Minus(x), Exp.IntLit(1))
            else -> bind(x) { v -> Exp.Sub(Exp.Add(v, lit(m)), Exp.Mul(Exp.IntLit(2), andConstant(width, v, m))) }
        }
    }

    /**
     * [a] [operation] [b]. When one operand visibly has its low `k` bits clear, the value for the other operand in
     * `[0, 2^k)`, and for `xor` also in `[-2^k, 0)`, is given directly, because the solver is slow to find `k` by itself.
     * The result mentions each compound operand once, so a chain of operations grows linearly. An operation with `1 shl d` on
     * `Int` stays one application, so that a trigger or a fact about bit counts can match it.
     */
    fun binary(width: Width, operation: Operation, a: Exp, b: Exp, pos: Position, info: Info): Exp {
        val left = a.constant()
        val right = b.constant()
        val masked = if (operation == Operation.And) lowMask(width, a, b) ?: lowMask(width, b, a) else null
        return when {
            left != null && right != null -> lit(fold(width, operation, left, right))
            right != null -> withConstant(width, operation, a, right)
            left != null -> withConstant(width, operation, b, left)
            // Operands with no bit in common add up to the same value under `or` and `xor`.
            width.possibleBits(a) and width.possibleBits(b) == 0L -> when (operation) {
                Operation.And -> Exp.IntLit(0)
                Operation.Or, Operation.Xor -> Exp.Add(a, b, pos, info)
            }
            masked != null -> masked
            width == Width.Int && (a.isShiftedOne() || b.isShiftedOne()) -> functions.getValue(width to operation).toFuncApp(listOf(a, b), pos, info)
            width.lowZeroBound(b) != null -> aboveLowBits(width, operation, a, b, pos, info) { low, shifted -> listOf(low, shifted) }
            width.lowZeroBound(a) != null -> aboveLowBits(width, operation, b, a, pos, info) { low, shifted -> listOf(shifted, low) }
            else -> functions.getValue(width to operation).toFuncApp(listOf(a, b), pos, info)
        }
    }

    /** [low] [operation] [shifted], where [shifted] has a [lowZeroBound] and [order] gives the arguments of the general case. */
    private fun aboveLowBits(
        width: Width, operation: Operation, low: Exp, shifted: Exp, pos: Position, info: Info, order: (Exp, Exp) -> List<Exp>,
    ): Exp {
        val variableShift = (shifted as? Exp.FuncApp)?.takeIf { it.variableLeftShift(width) != null }
        return bind(listOf(low) + (variableShift?.args ?: listOf(shifted))) { bound ->
            val l = bound.first()
            val s = variableShift?.copy(args = bound.drop(1)) ?: bound.last()
            val power = checkNotNull(width.lowZeroBound(variableShift?.let { s } ?: shifted))
            val general = functions.getValue(width to operation).toFuncApp(order(l, s), pos, info)
            val disjoint = Exp.And(Exp.IntLit(0) le l, l lt power)
            val rest = if (operation == Operation.Xor) {
                val signExtends = Exp.And(Exp.Minus(power) le l, l lt Exp.IntLit(0))
                Exp.TernaryExp(signExtends, Exp.Sub(l, s), general, pos, info)
            } else general
            Exp.TernaryExp(disjoint, if (operation == Operation.And) Exp.IntLit(0) else Exp.Add(l, s), rest, pos, info)
        }
    }

    /** `2^k` for the number k of low bits that are clear in [e], from a variable left shift or from its possible bits. */
    private fun Width.lowZeroBound(e: Exp): Exp? {
        e.variableLeftShift(this)?.let { return powers.getValue(this).toFuncApp(listOf(it)) }
        val bits = possibleBits(e)
        val k = bits.countTrailingZeroBits()
        return if (bits != 0L && k in 1 until this.bits) pow2(k) else null
    }

    /**
     * `x and ((1 shl s) - 1)` as `x mod 2^s`, keeping the lets around the mask so that their checks still apply. For
     * `s mod bits == bits - 1` the wrapped mask is the maximum value, whose `and` is also the remainder by `2^s`.
     */
    private fun lowMask(width: Width, x: Exp, mask: Exp): Exp? {
        val depth = maxOf(x.bindingDepth(), mask.bindingDepth()) + 1
        val bound = if (x.isAtomic()) x else Var(BitwiseOperandName(depth), Type.Int).use()
        val result = mask.replaceLowMask(width) { s -> Exp.Mod(bound, powers.getValue(width).toFuncApp(listOf(s))) } ?: return null
        return if (bound === x) result else Exp.LetBinding(Var(BitwiseOperandName(depth), Type.Int).decl(), x, result)
    }

    /** [mask] with its innermost `(1 shl s) - 1` replaced by [replacement] of `s`, or null for another shape. */
    private fun Exp.replaceLowMask(width: Width, replacement: (Exp) -> Exp): Exp? = when (this) {
        is Exp.WithInfo -> inner.replaceLowMask(width, replacement)
        is Exp.LetBinding -> body.replaceLowMask(width, replacement)?.let { Exp.LetBinding(variable, varExp, it, pos, info) }
        is Exp.TernaryExp -> wrappedInt()?.takeIf { width == Width.Int }?.replaceLowMask(width, replacement)
        is Exp.Sub -> {
            val shift = left.unboxed() as? Exp.FuncApp
            val leftShift = shiftFunctions.getValue(width to Shift.Left).name
            if (right.unboxed().constant() == 1L && shift?.functionName == leftShift && shift.args[0].unboxed().constant() == 1L) {
                replacement(shift.args[1])
            } else null
        }
        else -> null
    }

    /** The value that this expression wraps to `Int`, if it has the form of [OperatorExpEmbeddings.wrapInt]. */
    private fun Exp.TernaryExp.wrappedInt(): Exp? =
        (elseExp as? Exp.TernaryExp)?.elseExp?.takeIf { OperatorExpEmbeddings.wrapInt(it) == this }

    /** [e] without info and without an unboxing of a boxing. */
    private fun Exp.unboxed(): Exp {
        if (this is Exp.WithInfo) return inner.unboxed()
        if (this !is Exp.DomainFuncApp) return this
        val boxed = args.singleOrNull() as? Exp.DomainFuncApp ?: return this
        val value = boxed.args.singleOrNull() ?: return this
        val outerFunction = function
        val innerFunction = boxed.function
        return if (boxings.any { it.fromRef == outerFunction && it.toRef == innerFunction }) value.unboxed() else this
    }

    private val boxings get() = listOf(RuntimeTypeDomain.intInjection, RuntimeTypeDomain.longInjection)

    /** `1 shl d` on `Int` for a variable d, which the facts about bit counts treat as a single bit. */
    private fun Exp.isShiftedOne(): Boolean {
        val shift = unboxed()
        return shift.variableLeftShift(Width.Int) != null && (shift as Exp.FuncApp).args[0].unboxed().constant() == 1L
    }

    /** The distance of a left shift by a variable distance. */
    private fun Exp.variableLeftShift(width: Width): Exp? =
        (this as? Exp.FuncApp)?.takeIf { it.functionName == shiftFunctions.getValue(width to Shift.Left).name }?.args?.get(1)

    private val Width.allBits get() = -1L ushr (Long.SIZE_BITS - bits)

    private fun Exp.powerOfTwo(): Int? = constant()?.takeIf { it > 0 && it and (it - 1) == 0L }?.countTrailingZeroBits()
        ?: (this as? Exp.Minus)?.let { if ((it.arg as? Exp.IntLit)?.value == Long.MIN_VALUE) LONG_SIGN_BIT else null }
        ?: (this as? Exp.Mul)?.let { if (it.left.constant() == 2L && it.right.powerOfTwo() == LONG_SIGN_BIT) Long.SIZE_BITS else null }

    @WrappingLongArithmetic
    private fun lowBits(width: Width, k: Int): Long = if (k >= width.bits) width.allBits else (1L shl k) - 1

    /**
     * The bits of [e]'s two's-complement pattern that may be set, recovered from the shapes this object builds and
     * from remainders by powers of two: `x mod 2^hi - x mod 2^lo` keeps the bits `[lo, hi)` of `x`, and `x - x mod 2^lo`
     * those from `lo` up. A shape it does not recognise may set every bit.
     */
    private fun Width.possibleBits(e: Exp): Long {
        e.constant()?.let { return it and allBits }
        return when (e) {
            is Exp.WithInfo -> possibleBits(e.inner)
            is Exp.Mod -> e.right.powerOfTwo()?.let { k -> possibleBits(e.left) and lowBits(this, k) } ?: allBits
            is Exp.Sub -> {
                val removed = e.right as? Exp.Mod
                val kept = e.left as? Exp.Mod
                val lo = removed?.right?.powerOfTwo()
                val hi = kept?.takeIf { it.left == removed?.left }?.right?.powerOfTwo()
                when {
                    lo == null -> allBits
                    e.left == removed.left -> possibleBits(e.left) and lowBits(this, lo).inv()
                    hi != null && lo < hi -> possibleBits(kept.left) and lowBits(this, hi) and lowBits(this, lo).inv()
                    else -> allBits
                }
            }
            is Exp.Add -> {
                val left = possibleBits(e.left)
                val right = possibleBits(e.right)
                if (left and right == 0L) left or right else allBits
            }
            is Exp.Div -> {
                val s = e.right.powerOfTwo() ?: return allBits
                val dividend = e.left
                // An unsigned shift divides the pattern read as unsigned; a signed one extends the sign.
                if (dividend is Exp.Mod && dividend.right.powerOfTwo() == bits) possibleBits(dividend.left) ushr s
                else {
                    val bitsOf = possibleBits(dividend)
                    val sign = bitsOf ushr (bits - 1) and 1L
                    ((bitsOf ushr s) or (if (sign == 1L) allBits and (allBits ushr s).inv() else 0L)) and allBits
                }
            }
            // In range, a product with `2^s` is the pattern shifted left.
            is Exp.Mul -> e.right.powerOfTwo()?.let { s -> possibleBits(e.left) shl s and allBits } ?: allBits
            // A left shift: `let u == (x * 2^s) [mod 2^bits] in (u >= 2^(bits-1) ? u - 2^bits : u)`.
            is Exp.LetBinding -> {
                val wrapped = e.varExp.let { if (it is Exp.Mod && it.right.powerOfTwo() == bits) it.left else it }
                if (wrapped is Exp.Mul && e.body == signed(Exp.LocalVar(e.variable.name, Type.Int))) possibleBits(wrapped) else allBits
            }
            is Exp.FuncApp -> {
                val operation = functions.entries.firstOrNull { it.value.name == e.functionName && it.key.first == this }?.key?.second
                when (operation) {
                    Operation.And -> possibleBits(e.args[0]) and possibleBits(e.args[1])
                    Operation.Or, Operation.Xor -> possibleBits(e.args[0]) or possibleBits(e.args[1])
                    null -> allBits
                }
            }
            else -> allBits
        }
    }

    fun inv(a: Exp): Exp = a.constant()?.let { lit(it.inv()) } ?: Exp.Sub(Exp.Minus(a), Exp.IntLit(1))

    @WrappingNarrowing
    private fun shiftConstant(width: Width, shift: Shift, x: Exp, distance: Int): Exp {
        val s = distance and (width.bits - 1)
        val value = x.constant()
        if (value != null) {
            return lit(
                when (width) {
                    Width.Int -> when (shift) {
                        Shift.Left -> value.toInt() shl s
                        Shift.Right -> value.toInt() shr s
                        Shift.UnsignedRight -> value.toInt() ushr s
                    }.toLong()
                    Width.Long -> when (shift) {
                        Shift.Left -> value shl s
                        Shift.Right -> value shr s
                        Shift.UnsignedRight -> value ushr s
                    }
                }
            )
        }
        if (s == 0) return x
        // Viper's division and remainder by a positive divisor round toward negative infinity.
        return when (shift) {
            Shift.Left -> leftShift(width, x, s)
            Shift.Right -> Exp.Div(x, pow2(s))
            Shift.UnsignedRight -> Exp.Div(Exp.Mod(x, width.modulus), pow2(s))
        }
    }

    @WrappingNarrowing
    fun shift(width: Width, shift: Shift, x: Exp, distance: Exp, pos: Position, info: Info): Exp {
        val d = distance.constant() ?: return shiftFunctions.getValue(width to shift).toFuncApp(listOf(x, distance), pos, info)
        return shiftConstant(width, shift, x, d.toInt())
    }

    private fun name(prefix: String, width: Width, suffix: String = "") = DomainAssociatedFuncName("$prefix${width.name}$suffix")

    private fun bit(x: Exp, i: Int): Exp = Exp.Mod(if (i == 0) x else Exp.Div(x, pow2(i)), Exp.IntLit(2))

    /** The bitwise result as a sum of the bits' weights; the top bit weighs `-2^(bits-1)`. */
    private fun bitSum(width: Width, operation: Operation, a: Exp, b: Exp): Exp = (0 until width.bits).map { i ->
        val ones = Exp.Add(bit(a, i), bit(b, i))
        val set = when (operation) {
            Operation.And -> ones eq Exp.IntLit(2)
            Operation.Or -> ones ge Exp.IntLit(1)
            Operation.Xor -> ones eq Exp.IntLit(1)
        }
        val weight = if (i == width.bits - 1) Exp.Minus(width.signBit) else pow2(i)
        Exp.TernaryExp(set, weight, Exp.IntLit(0))
    }.reduce<Exp, Exp> { sum, term -> Exp.Add(sum, term) }

    /** Some `k` has one operand in `[0, 2^k)` and the other a multiple of `2^k`, so no bit is set in both. */
    private fun disjoint(width: Width, a: Exp, b: Exp): Exp = (1 until width.bits).flatMap { k ->
        fun below(x: Exp) = Exp.And(Exp.IntLit(0) le x, x lt pow2(k))
        fun above(x: Exp) = Exp.Mod(x, pow2(k)) eq Exp.IntLit(0)
        listOf(Exp.And(below(a), above(b)), Exp.And(below(b), above(a)))
    }.reduce<Exp, Exp> { any, case -> Exp.Or(any, case) }

    /** Some `k` has [negative] in `[-2^k, 0)` and [multiple] a multiple of `2^k`, so every bit of [multiple] is set in [negative]. */
    private fun signExtendsOver(width: Width, negative: Exp, multiple: Exp): Exp = anyBitIndex(width) { k ->
        Exp.And(Exp.And(Exp.Minus(pow2(k)) le negative, negative lt Exp.IntLit(0)), isMultiple(multiple, k))
    }

    private fun isMultiple(x: Exp, k: Int): Exp = Exp.Mod(x, pow2(k)) eq Exp.IntLit(0)

    private fun anyBitIndex(width: Width, condition: (Int) -> Exp): Exp =
        (1 until width.bits).map(condition).reduce<Exp, Exp> { any, case -> Exp.Or(any, case) }

    private val definitions: Map<Pair<Width, Operation>, BitwiseDomain.Operation> = Width.entries.flatMap { w ->
        Operation.entries.map { op -> (w to op) to BitwiseDomain.Operation("bit${op.name}${w.name}Value") }
    }.toMap()

    private val functions: Map<Pair<Width, Operation>, Function> = definitions.mapValues { (key, definition) ->
        val (width, operation) = key
        FunctionBuilder.build(name("bit${operation.name}", width)) {
            val a = argument(Type.Int)
            val b = argument(Type.Int)
            returns(Type.Int)
            body { definition.value(a, b) }
        }
    }

    /** The operand conditions that decide [operation] on [a] and [b] without the bitwise sum, with the value under each. */
    private fun cases(width: Width, operation: Operation, a: Exp, b: Exp): List<Pair<Exp, Exp>> {
        val zero = Exp.IntLit(0)
        val minusOne = lit(-1)
        fun isZero(x: Exp) = Exp.Not(Exp.Or(x ge Exp.IntLit(1), x le lit(-1)))
        fun isMinusOne(x: Exp) = Exp.Not(Exp.Or(x ge zero, x le lit(BELOW_MINUS_ONE)))
        fun not(x: Exp) = Exp.Sub(Exp.Minus(x), Exp.IntLit(1))
        fun disjointSum() = disjoint(width, a, b) to wrap(width, Exp.Add(a, b))
        return when (operation) {
            // A low mask `2^k - 1`, such as `(1 shl k) - 1`, keeps the remainder by `2^k`.
            Operation.And -> listOf(isZero(b) to zero, isMinusOne(b) to a, isZero(a) to zero, isMinusOne(a) to b) +
                (1 until width.bits).flatMap { k ->
                    val mask = Exp.Sub(pow2(k), Exp.IntLit(1))
                    listOf((b eq mask) to Exp.Mod(a, pow2(k)), (a eq mask) to Exp.Mod(b, pow2(k)))
                } + (disjoint(width, a, b) to zero)
            Operation.Or ->
                listOf(isZero(b) to a, isMinusOne(b) to minusOne, isZero(a) to b, isMinusOne(a) to minusOne, disjointSum())
            Operation.Xor ->
                listOf(
                    isZero(b) to a, isMinusOne(b) to not(a), isZero(a) to b, isMinusOne(a) to not(b), disjointSum(),
                    signExtendsOver(width, a, b) to wrap(width, Exp.Sub(a, b)),
                    signExtendsOver(width, b, a) to wrap(width, Exp.Sub(b, a)),
                )
        }
    }

    /** The names of the domain functions that [domain] declares on demand. */
    val domainFunctionNames: Set<SymbolicName>
        get() = (definitions.values.map { it.value } + leftShifts.values + leadingZeros.values + BitCountFacts.count + BitCountFacts.lowest).map { it.name }.toSet()

    /**
     * The definitions of the functions among [used], or `null` when there are none. With the facts about bit counts, the
     * operations on `Int` have no bitwise sum, because a proof that expands both takes minutes.
     */
    fun domain(used: Set<SymbolicName>): BitwiseDomain? {
        val counts = countFacts(used)
        val retained = definitions.filterValues { it.value.name in used }.map { (key, operator) ->
            val (width, operation) = key
            val sum = { a: Exp, b: Exp -> bitSum(width, operation, a, b) }
            BitwiseDomain.Definition(operator, { a, b -> cases(width, operation, a, b) }, sum.takeUnless { counts != null && width == Width.Int })
        }
        val shifts = leftShifts.filterValues { it.name in used }.map { (width, function) ->
            BitwiseDomain.LeftShift(function, value = { x, d -> wrap(width, Exp.Mul(x, powerTable(width, d))) },
                bound = { d -> Exp.Sub(width.signBit, powerTable(width, d)) }, omitsOne = counts != null && width == Width.Int)
        }
        val zeros = leadingZeros.filterValues { it.name in used }.map { (width, function) -> BitwiseDomain.LeadingZeros(function, width.bits, ::pow2) }
        val bits = if (counts == null) shiftedOnes(used) else emptyList()
        return BitwiseDomain(retained, shifts, bits, zeros, counts).takeIf { it.functions.isNotEmpty() }
    }

    private fun shiftedOnes(used: Set<SymbolicName>): List<BitwiseDomain.ShiftedOne> {
        val shift = leftShifts.getValue(Width.Int).takeIf { it.name in used } ?: return emptyList()
        return Operation.entries.map { it to definitions.getValue(Width.Int to it).value }.filter { (_, value) -> value.name in used }
            .map { (operation, value) ->
                BitwiseDomain.ShiftedOne(value, shift, { x, bit -> if (operation == Operation.And) Exp.IntLit(0) else Exp.Add(x, bit) },
                    { x: Exp, bit: Exp -> Exp.Sub(x, bit) }.takeIf { operation == Operation.Xor })
            }
    }

    private fun countFacts(used: Set<SymbolicName>): BitCountFacts? {
        val usesLowest = BitCountFacts.lowest.name in used
        if (!usesLowest && BitCountFacts.count.name !in used) return null
        fun DomainFunc.ifUsed() = takeIf { it.name in used }
        fun operation(operation: Operation) = definitions.getValue(Width.Int to operation).value.ifUsed()
        return BitCountFacts(
            operation(Operation.And), operation(Operation.Or), operation(Operation.Xor), leftShifts.getValue(Width.Int).ifUsed(), usesLowest,
        )
    }

    /**
     * `2^(d mod bits)` as a table of literals. Once the solver has split on the distance, the shift multiplies or
     * divides by a constant; a case split over shifted values instead is much slower in loops.
     */
    private val powers: Map<Width, Function> = Width.entries.associateWith { width ->
        FunctionBuilder.build(name("powerOfTwo", width)) {
            val distance = argument(Type.Int)
            returns(Type.Int)
            postcondition { result ge Exp.IntLit(1) }
            body { powerTable(width, distance) }
        }
    }

    private fun powerTable(width: Width, distance: Exp): Exp {
        val masked = Exp.Mod(distance, Exp.IntLit(width.bits))
        return (width.bits - 1 downTo 1).fold(Exp.IntLit(1) as Exp) { rest, k -> Exp.TernaryExp(masked eq Exp.IntLit(k), pow2(k), rest) }
    }

    /**
     * Left shifts by a variable distance `d`. The result is a multiple of `2^(d mod bits)` below `2^(bits-1)`, so it is at
     * most `2^(bits-1) - 2^(d mod bits)`. The solver finds that bound only by a slow split on the distance.
     */
    private val leftShifts: Map<Width, DomainFunc> =
        Width.entries.associateWith { BitwiseDomain.function("shiftLeft${it.name}Value", Type.Int) }

    /** A shift by a variable distance. */
    private val shiftFunctions: Map<Pair<Width, Shift>, Function> = Width.entries.flatMap { width ->
        Shift.entries.map { shift ->
            (width to shift) to FunctionBuilder.build(name("shift${shift.name}", width)) {
                val x = argument(Type.Int)
                val distance = argument(Type.Int)
                returns(Type.Int)
                body {
                    val power = powers.getValue(width).toFuncApp(listOf(distance))
                    when (shift) {
                        Shift.Left -> leftShifts.getValue(width)(x, distance)
                        Shift.Right -> Exp.Div(x, power)
                        Shift.UnsignedRight -> Exp.TernaryExp(
                            Exp.Mod(distance, Exp.IntLit(width.bits)) eq Exp.IntLit(0), x,
                            Exp.Div(Exp.Mod(x, width.modulus), power),
                        )
                    }
                }
            }
        }
    }.toMap()

    val leadingZeros: Map<Width, DomainFunc> =
        Width.entries.associateWith { BitwiseDomain.unaryFunction("countLeadingZeroBits${it.name}Value") }

    private fun unaryFunction(name: String, value: DomainFunc): Function = FunctionBuilder.build(DomainAssociatedFuncName(name)) {
        val x = argument(Type.Int)
        returns(Type.Int)
        body { value(x) }
    }

    private val countFunction = unaryFunction("bitCountInt", BitCountFacts.count)
    private val lowMaskFunction = unaryFunction("lowMaskInt", BitCountFacts.lowMask)
    private val lowestFunction = unaryFunction("lowestBitInt", BitCountFacts.lowest)

    private val leadingZerosFunctions: Map<Width, Function> =
        leadingZeros.mapValues { (width, function) -> unaryFunction("leadingZeros${width.name}", function) }

    /** Declared in every program and removed when no operation calls them. */
    val allFunctions: List<Function>
        get() = functions.values + powers.values + shiftFunctions.values + leadingZerosFunctions.values + countFunction + lowMaskFunction + lowestFunction

    @WrappingNarrowing
    fun countOneBits(x: Exp, pos: Position, info: Info): Exp =
        x.constant()?.let { lit(it.toInt().countOneBits().toLong()) } ?: countFunction.toFuncApp(listOf(x.withLiteralsAsOperations()), pos, info)

    @WrappingNarrowing
    fun takeLowestOneBit(x: Exp, pos: Position, info: Info): Exp =
        x.constant()?.let { lit(it.toInt().takeLowestOneBit().toLong()) } ?: lowestFunction.toFuncApp(listOf(x), pos, info)

    @WrappingNarrowing
    fun countLeadingZeroBits(width: Width, x: Exp, pos: Position, info: Info): Exp = x.constant()?.let {
        lit((if (width == Width.Int) it.toInt().countLeadingZeroBits() else it.countLeadingZeroBits()).toLong())
    } ?: leadingZerosFunctions.getValue(width).toFuncApp(listOf(x), pos, info)

    /**
     * This expression with the arithmetic that encodes an `and` with a low mask, or an `or` or `xor` with a literal, replaced by
     * the operation, which the facts about bit counts mention.
     */
    private fun Exp.withLiteralsAsOperations(): Exp = when (val e = unboxed()) {
        is Exp.LetBinding -> Exp.LetBinding(e.variable, e.varExp.withLiteralsAsOperations(), e.body.withLiteralsAsOperations(), e.pos, e.info)
        is Exp.FuncApp -> if (functions.any { (key, function) -> key.first == Width.Int && function.name == e.functionName })
            e.copy(args = e.args.map { it.withLiteralsAsOperations() }) else this
        is Exp.Mod -> e.lowMaskOperand()?.let { mask -> intOperation(Operation.And, e.left.withLiteralsAsOperations(), mask) } ?: this
        is Exp.Sub -> e.literalOperation() ?: this
        else -> this
    }

    /** The mask m for which this remainder is `left and m`, if its divisor is a power of two from this object. */
    private fun Exp.Mod.lowMaskOperand(): Exp? {
        val power = right
        if (power is Exp.FuncApp && power.functionName == powers.getValue(Width.Int).name) return lowMaskFunction.toFuncApp(power.args)
        return power.powerOfTwo()?.takeIf { it < Width.Int.bits }?.let { Exp.Sub(power, Exp.IntLit(1)) }
    }

    /** The `or` or `xor` with a literal whose encoding by [withConstant] is this difference. */
    private fun Exp.Sub.literalOperation(): Exp? {
        val sum = left as? Exp.Add ?: return null
        val literal = sum.right.constant() ?: return null
        val operation = listOf(Operation.Or, Operation.Xor).firstOrNull { withConstant(Width.Int, it, sum.left, literal) == this }
        return operation?.let { intOperation(it, sum.left.withLiteralsAsOperations(), sum.right) }
    }

    private fun intOperation(operation: Operation, a: Exp, b: Exp): Exp =
        functions.getValue(Width.Int to operation).toFuncApp(listOf(a, b))

    /** Kotlin's operator names; each is unchecked, as its result is always representable. */
    val binaryTemplates: Map<Pair<Width, String>, BinaryOperatorExpEmbeddingTemplate> = Width.entries.flatMap { width ->
        val logical = Operation.entries.map { op ->
            (width to op.name.lowercase()) to buildBinaryOperator {
                setName("${op.name.lowercase()}${width.name}s")
                withSignature {
                    withParam { existing(width.pretype) }; withParam { existing(width.pretype) }
                    withReturnType { existing(width.pretype) }
                }
                viperImplementation { binary(width, op, args[0], args[1], pos, info) }
                expandInline()
            }
        }
        val shifts = mapOf(Shift.Left to "shl", Shift.Right to "shr", Shift.UnsignedRight to "ushr").map { (shift, kotlinName) ->
            (width to kotlinName) to buildBinaryOperator {
                setName("$kotlinName${width.name}")
                withSignature {
                    withParam { existing(width.pretype) }; withParam { int() }
                    withReturnType { existing(width.pretype) }
                }
                viperImplementation { shift(width, shift, args[0], args[1], pos, info) }
                expandInline()
            }
        }
        logical + shifts
    }.toMap()

    val invTemplates: Map<Width, UnaryOperatorExpEmbeddingTemplate> = Width.entries.associateWith { width ->
        buildUnaryOperator {
            setName("inv${width.name}")
            withSignature { withParam { existing(width.pretype) }; withReturnType { existing(width.pretype) } }
            viperImplementation { inv(args[0]) }
            expandInline()
        }
    }

    /** The functions of one integer that the standard library declares as extensions, by receiver and name. */
    val countTemplates: Map<Pair<Width, String>, UnaryOperatorExpEmbeddingTemplate> = mapOf(
        countTemplate(Width.Int, "countOneBits", ::countOneBits),
        countTemplate(Width.Int, "takeLowestOneBit", ::takeLowestOneBit),
    ) + Width.entries.associate { width ->
        countTemplate(width, "countLeadingZeroBits") { x, pos, info -> countLeadingZeroBits(width, x, pos, info) }
    }

    private fun countTemplate(width: Width, name: String, implementation: (Exp, Position, Info) -> Exp) =
        (width to name) to buildUnaryOperator {
            setName("$name${width.name}")
            withSignature { withParam { existing(width.pretype) }; withReturnType { int() } }
            viperImplementation { implementation(args[0], pos, info) }
            expandInline()
        }

    val templates get() = binaryTemplates.values + invTemplates.values + countTemplates.values
}
