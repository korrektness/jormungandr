/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.common.ConversionOwnershipCondition
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.symbols.impl.*
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.embeddings.HandlerLabels
import org.jetbrains.kotlin.formver.core.embeddings.LabelEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.toLink
import org.jetbrains.kotlin.formver.core.embeddings.types.UnitTypeEmbedding
import org.jetbrains.kotlin.formver.core.names.ExhaustionLabelName

internal fun convertTry(tryExpression: FirTryExpression, data: StmtConversionContext): ExpEmbedding {
    if (data.exceptionalPostconditions.isNotEmpty()) {
        throw UnsupportedFeatureException(tryExpression.source, "`try` in a function with exceptional postconditions")
    }
    if (data.holdsOwnership(exempt = tryExpression.tryBlock)) {
        data.reportUnsupportedOwnership(tryExpression.source, ConversionOwnershipCondition.TryWithOwnership)
    }
    val finallyBlock = tryExpression.finallyBlock ?: return convertTryCatch(tryExpression, data)
    val exceptionName = data.tryExitLabelNameProducer.getFresh()
    val exceptionEntry = LabelEmbedding(exceptionName)
    val exhaustion = LabelEmbedding(ExhaustionLabelName(exceptionName.n))
    val finalEntry = LabelEmbedding(data.tryExitLabelNameProducer.getFresh())
    val body = data.withActiveCatchLabels(listOf(HandlerLabels(exceptionEntry, exhaustion))) { convertTryCatch(tryExpression, this) }
    val finalizer = data.withNewScope { convert(finallyBlock) }
    return TryFinally(
        body, finalizer, data.finallyRethrow(), data.resourceExhaustionExit(), exceptionEntry, exhaustion.toLink(), finalEntry,
    )
}

private fun convertTryCatch(tryExpression: FirTryExpression, data: StmtConversionContext): ExpEmbedding {
    val resultType = data.embedType(tryExpression.resolvedType)
    val result = if (resultType.pretype == UnitTypeEmbedding) null else data.freshAnonVar(resultType)
    fun capture(value: ExpEmbedding): ExpEmbedding = result?.let { Assign(it, value) } ?: value
    val (catchData, tryBody) = data.withCatches(tryExpression.catches) { catchData ->
        val escape = exceptionEscape?.let { if (tryExpression.catches.isEmpty()) it else it.forcing(KotlinCondition.ExceptionSource.TRY) }
        withExceptionEscape(escape) { withNewScope {
            GotoChainNode(null, capture(convertExpecting(tryExpression.tryBlock, tryExpression.resolvedType)), catchData.exitLabel.toLink())
        } }
    }
    val catches = catchData.blocks.map { catchBlock ->
        data.withNewScope {
            val parameter = catchBlock.firCatch.parameter
            // The value is the thrown exception, which we do not know, hence we do not initialise the exception variable.
            val paramDecl = declareLocalProperty(parameter.symbol, null)
            GotoChainNode(
                catchBlock.entryLabel,
                blockOf(
                    paramDecl,
                    paramDecl.variable.withInvariants(typeResolver) { proven = true; access = true },
                    capture(convertExpecting(catchBlock.firCatch.block, tryExpression.resolvedType))
                ),
                catchData.exitLabel.toLink()
            )
        }
    }
    return Block {
        result?.let { add(Declare(it, null)) }
        add(tryBody)
        addAll(catches)
        add(LabelExp(catchData.exitLabel))
        add(result ?: UnitLit)
    }
}
