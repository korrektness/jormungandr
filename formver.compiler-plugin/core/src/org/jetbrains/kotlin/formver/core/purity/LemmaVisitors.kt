/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.purity

import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.formver.common.PurityCondition
import org.jetbrains.kotlin.formver.common.PurityRule
import org.jetbrains.kotlin.formver.core.diagnostics.ErrorCollectionContext
import org.jetbrains.kotlin.formver.core.embeddings.expression.*

/** Accepts the converted call of [lemma] when evaluating its receivers and arguments has no effect. */
internal class LemmaArgumentVisitor(private val lemma: FirFunctionSymbol<*>) : ExprPurityVisitor(admitsInlinedCalls = true) {
    override fun visitInvocation(e: Invocation): Boolean = when (val target = e.target) {
        is InvocationTarget.Method -> target.callable.symbol == lemma && e.allChildrenPure(this)
        InvocationTarget.FunctionValue -> false
        is InvocationTarget.Unmodelled, is InvocationTarget.Write, is InvocationTarget.BuilderWrite, is InvocationTarget.ArrayBulkWrite -> super.visitInvocation(e)
    }
}

private class LemmaBodyVisitor : ExprPurityVisitor(admitsInlinedCalls = true) {
    override fun visitLemmaCall(e: LemmaCall): Boolean = true
    override fun visitAssert(e: Assert): Boolean = true
    override fun visitRefute(e: Refute): Boolean = true
    override fun visitFold(e: Fold): Boolean = true
    override fun visitUnfold(e: Unfold): Boolean = true
    override fun visitThrowsConditionCheck(e: ThrowsConditionCheck): Boolean = true
    override fun visitFunctionExp(e: FunctionExp): Boolean = e.allChildrenPure(this)
    override fun visitReturn(e: Return): Boolean = e.allChildrenPure(this)
    override fun visitWhile(e: While): Boolean = e.allChildrenPure(this)
    override fun visitGoto(e: Goto): Boolean = e.allChildrenPure(this)
    override fun visitLabelExp(e: LabelExp): Boolean = e.allChildrenPure(this)
    override fun visitNonDeterministically(e: NonDeterministically): Boolean = e.allChildrenPure(this)
    override fun visitObjectEquality(e: ObjectEquality): Boolean = e.executed.accept(this)
    override fun visitCheckedCast(e: CheckedCast): Boolean = e.imperative.accept(this)

    override fun visitBinaryOperatorExpEmbedding(e: BinaryOperatorExpEmbedding): Boolean =
        e.exceptionalExit == null && super.visitBinaryOperatorExpEmbedding(e)

    override fun visitBlock(e: Block): Boolean {
        val proven = e.exps.any { it is ThrowsConditionCheck }
        return e.exps.all { it is Unreachable && proven || it.accept(this) }
    }
}

/**
 * Reports the innermost parts of this `@Lemma` body, whose declaration is at [source], that a lemma may not contain. A
 * lemma writes nothing but its own locals, calls nothing but pure functions and lemmas, and assumes nothing from an
 * operation returning normally that it does not prove. An exceptional exit is accepted only with its
 * [ThrowsConditionCheck], which proves that a lemma never takes it. Running out of memory while concatenating strings
 * has no such check, so a concatenation is accepted only in an [Assert], [Refute] or [LemmaCall], which assume nothing
 * from it. An equality or a cast is checked in the form that executed code evaluates.
 */
internal fun ExpEmbedding.checkLemmaBody(source: KtSourceElement?, errors: ErrorCollectionContext) {
    val visitor = LemmaBodyVisitor()
    val reported = mutableSetOf<KtSourceElement?>()

    fun reject(part: ExpEmbedding, position: KtSourceElement?): Boolean {
        if (part.accept(visitor)) return false
        val inner = (part as? WithPosition)?.source ?: position
        val innermost = part.children().toList().map { reject(it, inner) }.none { it }
        if (innermost && reported.add(inner)) errors.reportPurityViolation(inner, PurityCondition(PurityRule.LEMMA_BODY))
        return true
    }
    reject(this, source)
}
