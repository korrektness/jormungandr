/*
 * Copyright 2010-2024 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.expression

import org.jetbrains.kotlin.formver.core.domains.InjectionImageFunction
import org.jetbrains.kotlin.formver.core.embeddings.ExpVisitor
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.viper.ast.Applicable
import org.jetbrains.kotlin.formver.viper.ast.Exp

interface InjectionBasedExpEmbedding : ExpEmbedding {
    val refsOperation: InjectionImageFunction
    val builtinsOperation
        get() = refsOperation.original
}

interface BinaryOperatorExpEmbedding : InjectionBasedExpEmbedding {
    val left: ExpEmbedding
    val right: ExpEmbedding
    val exceptionalExit: ExpEmbedding?
        get() = null

    override fun <R> accept(v: ExpVisitor<R>): R = v.visitBinaryOperatorExpEmbedding(this)

    override fun children(): Sequence<ExpEmbedding> = sequenceOf(left, right)
}

interface UnaryOperatorExpEmbedding : InjectionBasedExpEmbedding {
    val inner: ExpEmbedding

    override fun <R> accept(v: ExpVisitor<R>): R = v.visitUnaryOperatorExpEmbedding(this)

    override fun children(): Sequence<ExpEmbedding> = sequenceOf(inner)
}

sealed interface OperatorExpEmbeddingTemplate {
    val type: TypeEmbedding
    val refsOperation: InjectionImageFunction

    companion object {
        fun create(
            type: TypeEmbedding,
            refsOperation: InjectionImageFunction,
        ): OperatorExpEmbeddingTemplate? = when (refsOperation.formalArgs.size) {
            1 -> UnaryOperatorExpEmbeddingTemplate(type, refsOperation)
            2 -> BinaryOperatorExpEmbeddingTemplate(type, refsOperation)
            else -> null
        }
    }
}

class BinaryOperatorExpEmbeddingTemplate(
    override val type: TypeEmbedding,
    override val refsOperation: InjectionImageFunction
) :
    OperatorExpEmbeddingTemplate {
    operator fun invoke(
        left: ExpEmbedding,
        right: ExpEmbedding,
        sourceRole: SourceRole? = null,
        exceptionalExit: ExpEmbedding? = null,
    ): BinaryOperatorExpEmbedding =
        TemplateBinaryOperator(refsOperation, type, left, right, exceptionalExit, sourceRole)

    /** An application of this operator whose builtin form is [builtins] in place of the operator's Viper implementation. */
    fun withBuiltins(left: ExpEmbedding, right: ExpEmbedding, builtins: Applicable): BinaryOperatorExpEmbedding =
        BuiltinBinaryOperator(refsOperation, builtins, type, left, right)
}

class UnaryOperatorExpEmbeddingTemplate(
    override val type: TypeEmbedding,
    override val refsOperation: InjectionImageFunction
) :
    OperatorExpEmbeddingTemplate {
    operator fun invoke(inner: ExpEmbedding, sourceRole: SourceRole? = null): UnaryOperatorExpEmbedding =
        TemplateUnaryOperator(refsOperation, type, inner, sourceRole)
}

@Suppress("UseDataClass")
private class TemplateBinaryOperator(
    override val refsOperation: InjectionImageFunction,
    override val type: TypeEmbedding,
    override val left: ExpEmbedding,
    override val right: ExpEmbedding,
    override val exceptionalExit: ExpEmbedding?,
    override val sourceRole: SourceRole?,
) : BinaryOperatorExpEmbedding

@Suppress("UseDataClass")
private class BuiltinBinaryOperator(
    override val refsOperation: InjectionImageFunction,
    override val builtinsOperation: Applicable,
    override val type: TypeEmbedding,
    override val left: ExpEmbedding,
    override val right: ExpEmbedding,
) : BinaryOperatorExpEmbedding {
    override val sourceRole: SourceRole? = null
}

@Suppress("UseDataClass")
private class TemplateUnaryOperator(
    override val refsOperation: InjectionImageFunction,
    override val type: TypeEmbedding,
    override val inner: ExpEmbedding,
    override val sourceRole: SourceRole?,
) : UnaryOperatorExpEmbedding

fun List<ExpEmbedding>.toConjunction(): ExpEmbedding =
    if (isEmpty()) BooleanLit(true)
    else reduce { l, r -> OperatorExpEmbeddings.And(l, r) }

fun List<ExpEmbedding>.toDisjunction(): ExpEmbedding =
    if (isEmpty()) BooleanLit(false)
    else reduce { l, r -> OperatorExpEmbeddings.Or(l, r) }
