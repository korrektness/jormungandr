/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.types.type
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.embeddings.LabelEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.AddIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.GeIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.IterationSequenceAppend
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.IterationSequenceSize
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.LeIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.LtIntInt
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType

internal fun StmtConversionContext.convertElementLoop(forLoop: ForRangeLoop): ExpEmbedding {
    executionAudit.consume(forLoop.iteratorCall)
    val prelude = mutableListOf<ExpEmbedding>()
    val receiver = elementLoopReceiver(forLoop, prelude)
    val index = declareAnonVar(buildType { int() }, IntLit(0)).also(prelude::add).variable
    val specification = forLoop.body.firstOrNull()?.let(::extractLoopInvariantsCall)
    specification?.body?.rejectLoopElementReads(forLoop.variable.symbol)
    val prefix = specification?.valueParameters?.singleOrNull()?.let { parameter ->
        val type = parameter.symbol.resolvedReturnType.typeArguments.singleOrNull()?.type
        val elementType = checkNotNull(forLoop.variable.initializer).resolvedType
        if (type != elementType) {
            throw UnsupportedFeatureException(parameter.source, "iteration prefix of $type for elements of $elementType")
        }
        typeResolver.markIterationSequenceUsed()
        val empty = WithPosition(IterationSequenceOf(emptyList()), checkNotNull(specification.source), specificationSnapshot = true)
        val sequence = freshAnonVar(buildType { iterationSequence() })
        prelude.add(Declare(sequence, empty))
        parameter.symbol to sequence
    }
    val bounds = buildList {
        addAll(index.provenInvariants())
        add(GeIntInt(index, IntLit(0)))
        add(LeIntInt(index, receiver.length))
        prefix?.second?.let {
            addAll(it.provenInvariants())
            add(EqCmp(IterationSequenceSize(it), index))
        }
    }
    val loop = convertLoop(
        forLoop.loop, { LtIntInt(index, receiver.length) }, specification?.body, bounds, { loopHeadLabelName() }, prefix = prefix,
    ) {
        val element = declareLocalProperty(forLoop.variable.symbol, receiver.elementAt(index))
        val body = convertStatements(forLoop.body)
        val advance = Assign(index, AddIntInt(index, IntLit(1)))
        val remember = prefix?.second?.let {
            WithPosition(
                Assign(it, IterationSequenceAppend(it, IterationSequenceOf(listOf(element.variable)))),
                checkNotNull(forLoop.loop.source), specificationSnapshot = true,
            )
        }
        listOfNotNull(element, body, LabelExp(LabelEmbedding(continueLabelName())), remember, advance).toBlock()
    }
    return (prelude + loop).toBlock()
}

internal fun <R> StmtConversionContext.withLoopPrefix(
    prefix: Pair<FirValueParameterSymbol, VariableEmbedding>?,
    action: StmtConversionContext.() -> R,
): R {
    if (prefix == null) return action()
    val substitutions = mapOf<SubstitutedArgument, ExpEmbedding>(SubstitutedArgument.ValueParameter(prefix.first) to prefix.second)
    val resolver = InlineParameterResolver(substitutions, null, defaultResolvedReturnTarget)
    val factory = MethodContextFactory(signature, resolver, ownershipFrame, parent = this)
    return withNoScope { withMethodCtx(factory, action) }
}
