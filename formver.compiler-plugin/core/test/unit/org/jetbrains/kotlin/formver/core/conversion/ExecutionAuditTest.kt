package org.jetbrains.kotlin.formver.core.conversion

import net.jqwik.api.Example
import org.jetbrains.kotlin.fir.expressions.builder.buildBlock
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
}
