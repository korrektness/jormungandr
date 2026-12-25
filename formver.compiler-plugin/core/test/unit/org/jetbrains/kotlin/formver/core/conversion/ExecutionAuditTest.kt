package org.jetbrains.kotlin.formver.core.conversion

import net.jqwik.api.Example
import org.jetbrains.kotlin.fir.expressions.builder.buildArgumentList
import org.jetbrains.kotlin.fir.diagnostics.ConeSimpleDiagnostic
import org.jetbrains.kotlin.fir.expressions.builder.buildBlock
import org.jetbrains.kotlin.fir.expressions.builder.buildErrorExpression
import org.jetbrains.kotlin.fir.expressions.builder.buildStringConcatenationCall
import org.jetbrains.kotlin.fir.expressions.builder.buildThrowExpression
import org.jetbrains.kotlin.fir.expressions.builder.buildUnitExpression
import org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousFunctionSymbol
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import kotlin.test.assertFailsWith

class ExecutionAuditTest {
    @Example
    fun `consuming a block does not account for a throw inside it`() {
        val owner = FirAnonymousFunctionSymbol()
        val thrown = buildThrowExpression { exception = buildUnitExpression {} }
        val block = buildBlock { statements.add(thrown) }
        val incomplete = ExecutionAudit()
        incomplete.body(owner, block) { incomplete.consume(block) }
        assertFailsWith<SnaktInternalException> { incomplete.check() }

        val complete = ExecutionAudit()
        complete.body(owner, block) {
            complete.consume(block)
            complete.consume(thrown)
        }
        complete.check()
    }

    @Example
    fun `an operand needs an operand binder or an exemption but not both`() {
        val operand = buildUnitExpression {}
        val call = buildStringConcatenationCall {
            interpolationPrefix = ""
            argumentList = buildArgumentList { arguments.add(operand) }
        }
        fun audit(account: ExecutionAudit.() -> Unit) = ExecutionAudit().apply {
            body(FirAnonymousFunctionSymbol(), call) {
                consume(call)
                account()
            }
        }

        audit { evaluate(operand) }.check()
        audit { exempt(call) }.check()
        assertFailsWith<SnaktInternalException> { audit {}.check() }
        assertFailsWith<SnaktInternalException> {
            audit {
                evaluate(operand)
                exempt(call)
            }.check()
        }
    }

    @Example
    fun `a node of an unknown type is rejected although conversion consumed it`() {
        val unknown = buildErrorExpression { diagnostic = ConeSimpleDiagnostic("unlisted") }
        val audit = ExecutionAudit()
        audit.body(FirAnonymousFunctionSymbol(), unknown) { audit.consume(unknown) }
        assertFailsWith<SnaktInternalException> { audit.check() }
    }
}
