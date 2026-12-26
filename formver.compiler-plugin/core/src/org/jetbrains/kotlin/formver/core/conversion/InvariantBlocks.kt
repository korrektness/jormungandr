/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.symbols.impl.*
import org.jetbrains.kotlin.fir.types.isBoolean
import org.jetbrains.kotlin.fir.types.isUnit
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.isInvariantBuilderFunctionNamed
import org.jetbrains.kotlin.formver.core.linearization.*

private fun FirStatement.requireInvariant() {
    if (this !is FirExpression || !resolvedType.isBoolean) {
        throw UnsupportedFeatureException(source, "Every statement in invariant block must be a pure boolean invariant.")
    }
}

data class InvariantsAndTriggers(
    val invariants: List<ExpEmbedding>,
    val triggers: List<ExpEmbedding>
)

private fun FirBlock.isEmptyLambdaBody(): Boolean {
    if (statements.isEmpty()) return false
    return (statements.size == 1 && (statements.first() as? FirReturnExpression)?.result?.resolvedType?.isUnit ?: false)
}

/** Converts [statements], by default all of [block]'s, as invariants. */
fun StmtConversionContext.collectInvariants(block: FirBlock, statements: List<FirStatement> = block.statements): List<ExpEmbedding> =
    withSpecification { convertInvariants(block, statements) }

private fun StmtConversionContext.convertInvariants(block: FirBlock, statements: List<FirStatement>) = buildList {
    if (block.isEmptyLambdaBody()) {
        return@buildList
    }
    if (statements.any { it is org.jetbrains.kotlin.fir.declarations.FirProperty }) {
        val converted = statements.map { stmt ->
            if (stmt is org.jetbrains.kotlin.fir.declarations.FirProperty && ownershipFrame.analysis?.borrowedSource(stmt.symbol) != null)
                convert(stmt)
            else {
                stmt.requireInvariant()
                convert(stmt).withPosition(stmt.source)
            }
        }
        val expression = converted.dropLast(1).asReversed().fold(converted.last()) { tail, head ->
            if (head.ignoringMetaNodes() is Declare) blockOf(head, tail) else OperatorExpEmbeddings.And(head, tail)
        }
        add(expression)
    } else statements.forEach { stmt ->
        stmt.requireInvariant()
        add(convertNode(stmt).withPosition(stmt.source))
    }
}

/**
 * Attempts to extract trigger expressions from a triggers() function call.
 * Returns the list of trigger expressions if this is a triggers() call, or null otherwise.
 */
private fun StmtConversionContext.tryExtractTriggers(stmt: FirStatement): List<ExpEmbedding>? {
    if (stmt !is FirFunctionCall) return null

    val symbol = stmt.toResolvedCallableSymbol() as? FirFunctionSymbol<*>
    if (symbol?.isInvariantBuilderFunctionNamed("triggers") != true) return null

    val varargs = stmt.arguments.firstOrNull() as? FirVarargArgumentsExpression
        ?: throw IllegalArgumentException("triggers() function must have a single varargs parameter.")

    // TODO: check whether trigger is valid in Viper.
    return varargs.arguments.map { expr ->
        convertNode(expr)
    }
}

fun StmtConversionContext.collectInvariantsAndTriggers(block: FirBlock): InvariantsAndTriggers =
    withSpecification { convertInvariantsAndTriggers(block) }

private fun StmtConversionContext.convertInvariantsAndTriggers(block: FirBlock): InvariantsAndTriggers {
    val invariants = mutableListOf<ExpEmbedding>()
    val triggers = mutableListOf<ExpEmbedding>()

    block.statements.forEach { stmt ->
        val extractedTriggers = tryExtractTriggers(stmt)
        if (extractedTriggers != null) {
            for (trigger in extractedTriggers) triggers.add(trigger)
            return@forEach
        }

        // Otherwise, treat as invariant
        stmt.requireInvariant()
        invariants.add(convertNode(stmt).withPosition(stmt.source))
    }

    return InvariantsAndTriggers(invariants, triggers)
}
