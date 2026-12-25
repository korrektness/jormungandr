package org.jetbrains.kotlin.formver.viper

import org.jetbrains.kotlin.formver.core.domains.BitCountFacts
import org.jetbrains.kotlin.formver.core.domains.BitwiseDomain
import org.jetbrains.kotlin.formver.core.embeddings.expression.BitwiseOperators
import org.jetbrains.kotlin.formver.core.embeddings.expression.BitwiseOperators.Width
import org.jetbrains.kotlin.formver.core.names.QualifiedDomainFuncName
import org.jetbrains.kotlin.formver.core.names.UnqualifiedDomainFuncName
import org.jetbrains.kotlin.formver.viper.ast.DomainAxiom
import org.jetbrains.kotlin.formver.viper.ast.DomainFunc
import org.jetbrains.kotlin.formver.viper.ast.Exp
import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Z3 proves that the axioms of [BitwiseDomain] hold when its functions are the operations of 32-bit bit-vectors for `Int` and
 * of 64-bit ones for `Long`. A fallback has the value of its operation, and the condition for it holds everywhere. An integer
 * is a signed vector of twice the width, and each function reads the low half of its arguments.
 */
class BitwiseAxiomsTest {
    private val SymbolicName.label get() = ((this as QualifiedDomainFuncName).funcName as UnqualifiedDomainFuncName).baseName

    private val counts = setOf(BitCountFacts.count.name, BitCountFacts.lowest.name)
    private val leadingZeros = BitwiseOperators.leadingZeros.mapValues { it.value.name }
    private val intNames = (BitwiseOperators.domainFunctionNames - leadingZeros.values.toSet()).filter { "Long" !in it.label }.toSet()
    private val definitions = BitwiseOperators.domain(intNames - counts)!!.axioms
    private val longDefinitions = BitwiseOperators.domain(BitwiseOperators.domainFunctionNames - intNames - leadingZeros.values.toSet())!!.axioms
    private val facts = BitwiseOperators.domain(intNames)!!.axioms.filter { fact -> definitions.none { it.name == fact.name } }

    @Test
    fun `the definitions hold for operands in the range of Int`() = assertProved(definitions, Width.Int, assumeRange = true)

    @Test
    fun `the definitions hold for operands in the range of Long`() = assertProved(longDefinitions, Width.Long, assumeRange = true)

    @Test
    fun `the facts about bit counts hold for all integers`() = assertProved(facts, Width.Int, assumeRange = false)

    @Test
    fun `the facts about leading zeros hold for all integers`() = leadingZeros.forEach { (width, name) ->
        assertProved(BitwiseOperators.domain(setOf(name))!!.axioms, width, assumeRange = false)
    }

    private fun assertProved(axioms: List<DomainAxiom>, width: Width, assumeRange: Boolean) {
        assertTrue(axioms.isNotEmpty())
        val answers = axioms.associate { it.name to solve(query(it.exp, width, assumeRange)) }
        assertEquals(emptyMap(), answers.filterValues { it != "unsat" })
    }

    private fun solve(query: String): String {
        val process = ProcessBuilder(SiliconFrontend.locateZ3(), "-in", "-T:300").redirectErrorStream(true).start()
        process.outputStream.bufferedWriter().use { it.write(query) }
        return process.inputStream.bufferedReader().readText().trim()
    }

    private fun query(axiom: Exp, width: Width, assumeRange: Boolean): String = buildString {
        val bits = width.bits
        val term = Term(width)
        appendLine("(define-fun int ((x (_ BitVec $bits))) (_ BitVec ${2 * bits}) ((_ sign_extend $bits) x))")
        appendLine("(define-fun low ((x (_ BitVec ${2 * bits}))) (_ BitVec $bits) ((_ extract ${bits - 1} 0) x))")
        val ones = (0 until bits).map { "((_ extract $it $it) x)" }
        appendLine("(define-fun count ((x (_ BitVec $bits))) (_ BitVec ${2 * bits}) ${sum(ones, 2 * bits)})")
        val zeros = (0 until bits).map { "(ite (= (bvlshr x (_ bv$it $bits)) (_ bv0 $bits)) #b1 #b0)" }
        appendLine("(define-fun leadingZeros ((x (_ BitVec $bits))) (_ BitVec ${2 * bits}) ${sum(zeros, 2 * bits)})")
        for (variable in (axiom as? Exp.Forall)?.variables.orEmpty()) {
            val name = term.variable(variable.name)
            appendLine("(declare-const $name (_ BitVec ${2 * bits}))")
            if (assumeRange) appendLine("(assert (= $name (int (low $name))))")
        }
        appendLine("(assert (not ${term.of((axiom as? Exp.Forall)?.exp ?: axiom)}))")
        appendLine("(check-sat)")
    }

    /**
     * The sum of [terms] of [termBits] bits each as a vector of [resultBits] bits. The number of terms is a power of two. Each
     * addition of two terms has one bit more than they have, so none overflows.
     */
    private fun sum(terms: List<String>, resultBits: Int, termBits: Int = 1): String {
        fun String.extended(by: Int) = "((_ zero_extend $by) $this)"
        if (terms.size == 1) return terms.single().extended(resultBits - termBits)
        return sum(terms.chunked(2) { (left, right) -> "(bvadd ${left.extended(1)} ${right.extended(1)})" }, resultBits, termBits + 1)
    }

    private inner class Term(private val width: Width) {
        private val variables = mutableMapOf<SymbolicName, String>()

        fun variable(name: SymbolicName): String = variables.getOrPut(name) { "v${variables.size}" }

        fun of(e: Exp): String = when (e) {
            is Exp.WithInfo -> of(e.inner)
            is Exp.BoolLit -> e.value.toString()
            is Exp.IntLit -> literal(e.value.toBigInteger())
            is Exp.LocalVar -> variable(e.name)
            is Exp.Minus -> "(bvneg ${of(e.arg)})"
            is Exp.Add -> binary("bvadd", e.left, e.right)
            is Exp.Sub -> binary("bvsub", e.left, e.right)
            is Exp.Mul -> binary("bvmul", e.left, e.right)
            is Exp.Mod -> "(bvand ${of(e.left)} ${literal(powerOfTwo(e.right) - BigInteger.ONE)})"
            is Exp.Div -> "(bvashr ${of(e.left)} ${literal(powerOfTwo(e.right).lowestSetBit.toBigInteger())})"
            is Exp.And -> binary("and", e.left, e.right)
            is Exp.Or -> binary("or", e.left, e.right)
            is Exp.Implies -> binary("=>", e.left, e.right)
            is Exp.Not -> "(not ${of(e.arg)})"
            is Exp.EqCmp -> binary("=", e.left, e.right)
            is Exp.NeCmp -> binary("distinct", e.left, e.right)
            is Exp.LtCmp -> binary("bvslt", e.left, e.right)
            is Exp.LeCmp -> binary("bvsle", e.left, e.right)
            is Exp.GtCmp -> binary("bvsgt", e.left, e.right)
            is Exp.GeCmp -> binary("bvsge", e.left, e.right)
            is Exp.TernaryExp -> "(ite ${of(e.condExp)} ${of(e.thenExp)} ${of(e.elseExp)})"
            is Exp.LetBinding -> "(let ((${variable(e.variable.name)} ${of(e.varExp)})) ${of(e.body)})"
            is Exp.DomainFuncApp -> application(e.function, e.args.map { "(low ${of(it)})" })
            else -> error("No bit-vector term for $e")
        }

        private fun binary(operator: String, left: Exp, right: Exp) = "($operator ${of(left)} ${of(right)})"

        private fun literal(value: BigInteger): String {
            val pattern = value.mod(BigInteger.TWO.pow(2 * width.bits))
            return "#x" + pattern.toString(16).padStart(width.bits / 2, '0')
        }

        private fun powerOfTwo(e: Exp): BigInteger =
            constant(e)?.takeIf { it.signum() > 0 && it.bitCount() == 1 } ?: error("Not a literal power of two: $e")

        private fun constant(e: Exp): BigInteger? = when (e) {
            is Exp.IntLit -> e.value.toBigInteger()
            is Exp.Minus -> constant(e.arg)?.negate()
            is Exp.Mul -> constant(e.left)?.let { left -> constant(e.right)?.let { left * it } }
            else -> null
        }

        private fun application(function: DomainFunc, args: List<String>): String {
            val label = function.name.label
            val operands = args.joinToString(" ")
            if (label.endsWith("ValueExcluded") || label == "isDistanceInt") return "true"
            return when (label.removeSuffix("Fallback")) {
                "bitAnd${width.name}Value" -> "(int (bvand $operands))"
                "bitOr${width.name}Value" -> "(int (bvor $operands))"
                "bitXor${width.name}Value" -> "(int (bvxor $operands))"
                "shiftLeft${width.name}Value" -> "(int (bvshl ${args[0]} (bvand ${args[1]} (_ bv${width.bits - 1} ${width.bits}))))"
                BitwiseOperators.leadingZeros.getValue(width).name.label -> "(leadingZeros $operands)"
                BitCountFacts.count.name.label -> "(count $operands)"
                BitCountFacts.lowest.name.label -> "(int (bvand ${args[0]} (bvneg ${args[0]})))"
                BitCountFacts.meets.name.label -> "(distinct (bvand $operands) #x00000000)"
                BitCountFacts.lowMask.name.label -> "(int (bvsub (bvshl #x00000001 (bvand ${args[0]} #x0000001f)) #x00000001))"
                BitCountFacts.isMask.name.label -> "(and (= (bvand $operands (bvadd $operands #x00000001)) #x00000000) (bvsge $operands #x00000000))"
                BitCountFacts.rank.name.label -> "(count (bvand $operands))"
                BitCountFacts.contains.name.label -> "(= (bvand $operands) ${args[1]})"
                else -> error("No interpretation of $label")
            }
        }
    }
}
