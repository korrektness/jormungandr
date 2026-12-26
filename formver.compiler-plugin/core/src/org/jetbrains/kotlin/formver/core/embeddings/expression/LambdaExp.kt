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
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.expressions.FirBlock
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.core.conversion.ParameterResolver
import org.jetbrains.kotlin.formver.core.conversion.MethodContextFactory
import org.jetbrains.kotlin.formver.core.conversion.collectInvariants
import org.jetbrains.kotlin.formver.core.conversion.isLoopInvariantsCall
import org.jetbrains.kotlin.formver.core.conversion.StmtConversionContext
import org.jetbrains.kotlin.formver.core.conversion.SubstitutedArgument
import org.jetbrains.kotlin.formver.core.conversion.InlineBody
import org.jetbrains.kotlin.formver.core.conversion.capturedLocals
import org.jetbrains.kotlin.formver.core.conversion.capturedReceivers
import org.jetbrains.kotlin.formver.core.conversion.OldState
import org.jetbrains.kotlin.formver.core.conversion.insertInlineFunctionCall
import org.jetbrains.kotlin.formver.core.conversion.signatureHoldsOwnership
import org.jetbrains.kotlin.formver.core.description
import org.jetbrains.kotlin.formver.core.embeddings.ExpVisitor
import org.jetbrains.kotlin.formver.core.embeddings.callables.CallableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.callables.FunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.asTypeEmbedding

class LambdaExp(
    val signature: FunctionSignature,
    val function: FirAnonymousFunction,
    private val parentCtx: StmtConversionContext,
    override val labelName: String?,
    /** Each local `var` the lambda captures and assigns, with the flag that creating it as a value sets, or null if none is declared. */
    val sharedLocalFlags: Map<FirPropertySymbol, VariableEmbedding?>,
    /** The roots the lambda captures, which are shared once it exists as a value. */
    val capturedRoots: Map<FirBasedSymbol<*>, ExpEmbedding>,
    /** The number of loops that were being converted where the lambda is written. */
    val enclosingLoopCount: Int,
    private val samType: TypeEmbedding? = null,
    /** Whether the body is inserted during the call that receives the lambda value, where its captures are shared. */
    private val runsInPlace: Boolean = false,
) : CallableEmbedding,
    PlainNode,
    FunctionSignature by signature {
    override val type: TypeEmbedding
        get() = samType ?: callableType.asTypeEmbedding()

    /** The state that `old` reads in this lambda. */
    val oldState: OldState get() = parentCtx.oldState

    override fun insertCall(
        args: List<ExpEmbedding>,
        ctx: StmtConversionContext,
    ): ExpEmbedding {
        val inlineBody = function.body ?: throw IllegalArgumentException("Lambda ${function.description} has a null body.")
        inlineBody.statements.firstOrNull()?.takeIf { it.isLoopInvariantsCall() }?.let { invariants ->
            val call = ctx.callSite ?: throw SnaktInternalException(inlineBody.source, "An inline body is inserted outside a call.")
            if (ctx.recordRun(this, call)) ctx.attachLoopInvariants(invariants)
        }
        val nonReceiverParamNames = function.symbol.signatureParameterSymbols.map { SubstitutedArgument.ValueParameter(it) }
        //TODO: can lambdas have dispatch receiver?
        val receiverParamNames =
            listOfNotNull(function.receiverParameter?.let { SubstitutedArgument.ExtensionThis(it.symbol) })
        val roots = listOfNotNull(function.receiverParameter?.symbol) + function.symbol.signatureParameterSymbols
        if (runsInPlace) return ctx.insertInlineFunctionCall(
            InlineBody(function.symbol, inlineBody), signature, receiverParamNames + nonReceiverParamNames, roots, args, labelName,
            ctx.uniquenessAnalysisOf(function.symbol), parentCtx,
            sharedRoots = function.capturedLocals + function.capturedReceivers().keys,
        )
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

    /**
     * The invariants of [block], a `loopInvariants` block in this lambda, converted for the head of the loop that [ctx]
     * converts, in which [call] runs the lambda. They see the variables in scope where the lambda is written, and its
     * parameters as [parameters] resolves them.
     */
    fun invariantsAtLoopHead(
        block: FirBlock, parameters: ParameterResolver, call: FirElement, ctx: StmtConversionContext,
    ): List<ExpEmbedding> {
        val analysis = parentCtx.ownershipFrame.analysis?.takeIf { it.hasState(block) }
        val scope = ctx.ownershipFrame.scopeWith(ctx.retrievePropertiesAndParameters().toList())
        val frame = ctx.ownershipFrame.inlined(analysis, call, emptyList(), scope, ctx.signatureHoldsOwnership)
        val factory = MethodContextFactory(signature, parameters, frame, parentCtx)
        return ctx.withNoScope { withMethodCtx(factory) { withOldState(oldState) { collectInvariants(block) } } }
    }

    /** Records that the conversion creates this lambda as a value whose body is verified separately. */
    fun registerAsValue() {
        if (!runsInPlace) parentCtx.registerLambdaValue(function)
    }

    override fun <R> accept(v: ExpVisitor<R>): R = v.visitLambdaExp(this)
}
