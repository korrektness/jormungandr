package org.jetbrains.kotlin.formver.viper

import org.jetbrains.kotlin.formver.core.domains.BitCountFacts
import org.jetbrains.kotlin.formver.core.domains.BitwiseDomain
import org.jetbrains.kotlin.formver.core.embeddings.expression.BitwiseOperators
import org.jetbrains.kotlin.formver.core.names.QualifiedDomainFuncName
import org.jetbrains.kotlin.formver.core.names.UnqualifiedDomainFuncName
import org.jetbrains.kotlin.formver.viper.ast.DomainAxiom
import org.jetbrains.kotlin.formver.viper.ast.DomainFunc
import org.jetbrains.kotlin.formver.viper.ast.Exp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Z3 proves that the axioms of [BitwiseDomain] about `Int` hold when its functions are the operations of 32-bit
 * bit-vectors. A fallback has the value of its operation, and the condition for it holds everywhere. An integer is a signed 64-bit vector, and each function reads the low 32 bits of its arguments.
 */
class BitwiseAxiomsTest {
    private val SymbolicName.label get() = ((this as QualifiedDomainFuncName).funcName as UnqualifiedDomainFuncName).baseName

    private val counts = setOf(BitCountFacts.count.name, BitCountFacts.lowest.name)
    private val intNames = BitwiseOperators.domainFunctionNames.filter { "Long" !in it.label }.toSet()
    private val definitions = BitwiseOperators.domain(intNames - counts)!!.axioms
    private val facts = BitwiseOperators.domain(intNames)!!.axioms.filter { fact -> definitions.none { it.name == fact.name } }

    @Test
    fun `the definitions hold for operands in the range of Int`() = assertProved(definitions, assumeRange = true)

    @Test
    fun `the facts about bit counts hold for all integers`() = assertProved(facts, assumeRange = false)

    private fun assertProved(axioms: List<DomainAxiom>, assumeRange: Boolean) {
        assertTrue(axioms.isNotEmpty())
        val answers = axioms.associate { it.name to solve(query(it.exp, assumeRange)) }
        assertEquals(emptyMap(), answers.filterValues { it != "unsat" })
    }

    private fun solve(query: String): String {
        val process = ProcessBuilder(SiliconFrontend.locateZ3(), "-in", "-T:300").redirectErrorStream(true).start()
        process.outputStream.bufferedWriter().use { it.write(query) }
        return process.inputStream.bufferedReader().readText().trim()
    }

    private fun query(axiom: Exp, assumeRange: Boolean): String = buildString {
        val term = Term()
        appendLine("(define-fun int ((x (_ BitVec 32))) (_ BitVec 64) ((_ sign_extend 32) x))")
        appendLine("(define-fun low ((x (_ BitVec 64))) (_ BitVec 32) ((_ extract 31 0) x))")
        val bits = (0 until Int.SIZE_BITS).joinToString(" ") { "((_ zero_extend 63) ((_ extract $it $it) x))" }
        appendLine("(define-fun count ((x (_ BitVec 32))) (_ BitVec 64) (bvadd $bits))")
        for (variable in (axiom as? Exp.Forall)?.variables.orEmpty()) {
            val name = term.variable(variable.name)
            appendLine("(declare-const $name (_ BitVec 64))")
            if (assumeRange) appendLine("(assert (= $name (int (low $name))))")
        }
        appendLine("(assert (not ${term.of((axiom as? Exp.Forall)?.exp ?: axiom)}))")
        appendLine("(check-sat)")
    }

    private inner class Term {
        private val variables = mutableMapOf<SymbolicName, String>()

        fun variable(name: SymbolicName): String = variables.getOrPut(name) { "v${variables.size}" }

        fun of(e: Exp): String = when (e) {
            is Exp.WithInfo -> of(e.inner)
            is Exp.BoolLit -> e.value.toString()
            is Exp.IntLit -> literal(e.value)
            is Exp.LocalVar -> variable(e.name)
            is Exp.Minus -> "(bvneg ${of(e.arg)})"
            is Exp.Add -> binary("bvadd", e.left, e.right)
            is Exp.Sub -> binary("bvsub", e.left, e.right)
            is Exp.Mul -> binary("bvmul", e.left, e.right)
            is Exp.Mod -> "(bvand ${of(e.left)} ${literal(powerOfTwo(e.right) - 1)})"
            is Exp.Div -> "(bvashr ${of(e.left)} ${literal(powerOfTwo(e.right).countTrailingZeroBits().toLong())})"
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

        private fun literal(value: Long) = "#x%016x".format(value)

        private fun powerOfTwo(e: Exp): Long =
            (e as? Exp.IntLit)?.value?.takeIf { it.countOneBits() == 1 } ?: error("Not a literal power of two: $e")

        private fun application(function: DomainFunc, args: List<String>): String {
            val label = function.name.label
            val operands = args.joinToString(" ")
            if (label.endsWith("ValueExcluded")) return "true"
            return when (label.removeSuffix("Fallback")) {
                "bitAndIntValue" -> "(int (bvand $operands))"
                "bitOrIntValue" -> "(int (bvor $operands))"
                "bitXorIntValue" -> "(int (bvxor $operands))"
                "shiftLeftIntValue" -> "(int (bvshl ${args[0]} (bvand ${args[1]} #x0000001f)))"
                BitCountFacts.count.name.label -> "(count $operands)"
                BitCountFacts.lowest.name.label -> "(int (bvand ${args[0]} (bvneg ${args[0]})))"
                BitCountFacts.meets.name.label -> "(distinct (bvand $operands) #x00000000)"
                BitCountFacts.contains.name.label -> "(= (bvand $operands) ${args[1]})"
                else -> error("No interpretation of $label")
            }
        }
    }
}
