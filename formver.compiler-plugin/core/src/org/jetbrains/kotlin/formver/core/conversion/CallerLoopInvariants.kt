/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.declarations.FirAnonymousFunction
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.LambdaExp
import org.jetbrains.kotlin.formver.core.signatureParameterSymbols

/** The lambdas that a loop runs and that start with `loopInvariants`, each with a call that runs it. */
typealias LambdasWithInvariants = MutableMap<LambdaExp, FirElement>

/** The loops whose conversion is in progress. */
interface OpenLoops {
    /** The number of loops whose condition or body is being converted. */
    val openLoopCount: Int

    /**
     * Converts the condition or body of a loop with [convert], adding to [ran] the lambdas with leading `loopInvariants`
     * that it runs and that are written outside the loop.
     */
    fun <R> insideLoop(ran: LambdasWithInvariants, convert: () -> R): R

    /** Records that [call] runs [lambda] in each open loop that was opened after [lambda] was written; whether there is one. */
    fun recordRun(lambda: LambdaExp, call: FirElement): Boolean
}

class OpenLoopStack : OpenLoops {
    private val open = mutableListOf<LambdasWithInvariants>()

    override val openLoopCount: Int get() = open.size

    override fun <R> insideLoop(ran: LambdasWithInvariants, convert: () -> R): R {
        open += ran
        try {
            return convert()
        } finally {
            open.removeLast()
        }
    }

    override fun recordRun(lambda: LambdaExp, call: FirElement): Boolean {
        val loops = open.drop(lambda.enclosingLoopCount)
        loops.forEach { it.putIfAbsent(lambda, call) }
        return loops.isNotEmpty()
    }
}

/**
 * The invariants that the callers of the inline functions in progress state for a loop, in the `loopInvariants` that
 * lead the lambdas [ran] in it. Each is converted where its lambda is written, so it sees the variables there.
 */
fun StmtConversionContext.callerInvariants(ran: Map<LambdaExp, FirElement>): List<ExpEmbedding> = ran.flatMap { (lambda, call) ->
    val specification = lambda.function.body?.statements?.firstOrNull()?.let(::extractLoopInvariantsCall)
        ?: throw SnaktInternalException(lambda.function.source, "A lambda recorded in a loop has no leading `loopInvariants`.")
    specification.rejectIterationReads(lambda.function)
    val noParameters = InlineParameterResolver(emptyMap(), labelName = null, defaultResolvedReturnTarget)
    specification.body?.let { lambda.invariantsAtLoopHead(it, noParameters, call, this) }.orEmpty()
}

/** Rejects a read in these `loopInvariants` of a parameter or the receiver of [lambda], or of an iteration prefix. */
private fun FirAnonymousFunction.rejectIterationReads(lambda: FirAnonymousFunction) {
    if (valueParameters.isNotEmpty()) {
        throw UnsupportedFeatureException(source, "an iteration prefix invariant on a loop that is not a collection template")
    }
    val parameters = lambda.symbol.signatureParameterSymbols.toSet()
    val receiver = lambda.receiverParameter?.symbol
    body?.accept(object : FirVisitorVoid() {
        override fun visitElement(element: FirElement) {
            val read = when (element) {
                is FirThisReceiverExpression -> element.calleeReference.boundSymbol?.takeIf { it == receiver }
                is FirQualifiedAccessExpression -> element.calleeReference.symbol?.takeIf { it in parameters }
                else -> null
            }
            if (read != null) {
                throw UnsupportedFeatureException(element.source, "a loop invariant over a parameter or the receiver of the lambda it leads")
            }
            element.acceptChildren(this)
        }
    })
}
