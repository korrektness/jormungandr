/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.expression

import org.jetbrains.kotlin.formver.core.signatureParameterSymbols
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.formver.common.ConversionOwnershipCondition
import org.jetbrains.kotlin.fir.declarations.FirAnonymousFunction
import org.jetbrains.kotlin.formver.core.conversion.MethodConversionContext
import org.jetbrains.kotlin.formver.core.conversion.StmtConversionContext
import org.jetbrains.kotlin.formver.core.conversion.SubstitutedArgument
import org.jetbrains.kotlin.formver.core.conversion.InlineBody
import org.jetbrains.kotlin.formver.core.conversion.insertInlineFunctionCall
import org.jetbrains.kotlin.formver.core.description
import org.jetbrains.kotlin.formver.core.embeddings.ExpVisitor
import org.jetbrains.kotlin.formver.core.embeddings.callables.CallableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.callables.FunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.asTypeEmbedding

class LambdaExp(
    val signature: FunctionSignature,
    val function: FirAnonymousFunction,
    private val parentCtx: MethodConversionContext,
    override val labelName: String?,
    /** Each local `var` the lambda captures and assigns, with the flag that creating it as a value sets, or null if none is declared. */
    val sharedLocalFlags: Map<FirPropertySymbol, VariableEmbedding?>,
    /** The roots the lambda captures, which are shared once it exists as a value. */
    val capturedRoots: Map<FirBasedSymbol<*>, ExpEmbedding>,
    private val samType: TypeEmbedding? = null,
) : CallableEmbedding,
    ExpEmbedding,
    FunctionSignature by signature {
    override val type: TypeEmbedding
        get() = samType ?: callableType.asTypeEmbedding()

    override fun insertCall(
        args: List<ExpEmbedding>,
        ctx: StmtConversionContext,
    ): ExpEmbedding {
        val inlineBody = function.body ?: throw IllegalArgumentException("Lambda ${function.description} has a null body.")
        val nonReceiverParamNames = function.symbol.signatureParameterSymbols.map { SubstitutedArgument.ValueParameter(it) }
        //TODO: can lambdas have dispatch receiver?
        val receiverParamNames =
            listOfNotNull(function.receiverParameter?.let { SubstitutedArgument.ExtensionThis(it.symbol) })
        val roots = listOfNotNull(function.receiverParameter?.symbol) + function.symbol.signatureParameterSymbols
        // A lambda called in place is analysed as part of the function it is written in.
        val enclosingAnalysis = parentCtx.ownershipFrame.analysis
        val analysis = enclosingAnalysis?.takeIf { it.hasState(inlineBody) }
        if (enclosingAnalysis != null && analysis == null && enclosingAnalysis.ownsAnyPath) {
            ctx.reportUnsupportedOwnership(inlineBody.source, ConversionOwnershipCondition.MissingFacts(
                ConversionOwnershipCondition.MissingFactsRule.LAMBDA_BODY, function.symbol, function.source,
            ))
        }
        return ctx.insertInlineFunctionCall(
            InlineBody(function.symbol, inlineBody),
            signature,
            receiverParamNames + nonReceiverParamNames,
            roots,
            args,
            labelName,
            analysis,
            parentCtx,
        )
    }

    /** Records that the conversion creates this lambda as a value. */
    fun registerAsValue() = parentCtx.registerLambdaValue(function)

    override fun <R> accept(v: ExpVisitor<R>): R = v.visitLambdaExp(this)
}
