/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.KtFakeSourceElementKind
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.expressions.FirAnonymousFunctionExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirReturnExpression
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.expressions.unwrapArgument
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.UnitLit
import org.jetbrains.kotlin.formver.core.embeddings.expression.toBlock
import org.jetbrains.kotlin.formver.core.isFormverFunctionNamed
import org.jetbrains.kotlin.formver.core.isLemma

/** Converts the block of [call], a call of `proof`, where it stands. The block holds only calls that compiled code leaves out. */
internal fun StmtConversionContext.convertProofBlock(call: FirFunctionCall): ExpEmbedding {
    val block = call.arguments.single().unwrapArgument() as? FirAnonymousFunctionExpression
        ?: throw UnsupportedFeatureException(call.source, "`proof` of a function that is not a lambda literal")
    executionAudit.consume(block)
    val steps = block.anonymousFunction.body?.statements.orEmpty().map { it.implicitResult() ?: it }
    return withoutCheckedModes { withNewScope { steps.map { convert(proofStep(it)) } + UnitLit } }.toBlock()
}

/** The value of [this] when it is the return that Kotlin adds to the last expression of a lambda. */
private fun FirElement.implicitResult(): FirElement? =
    (this as? FirReturnExpression)?.takeIf { it.source?.kind is KtFakeSourceElementKind }?.result

private fun StmtConversionContext.proofStep(statement: FirElement): FirFunctionCall {
    val symbol = (statement as? FirFunctionCall)?.toResolvedCallableSymbol() as? FirFunctionSymbol<*>
    val isProofStep = symbol != null &&
            (symbol.isLemma(session) || symbol.isFormverFunctionNamed("verify") || symbol.isFormverFunctionNamed("refute"))
    if (!isProofStep) throw UnsupportedFeatureException(statement.source, "a statement of a `proof` block other than a call of `verify`, `refute` or a lemma")
    return statement as FirFunctionCall
}
