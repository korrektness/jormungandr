/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.ConeStarProjection
import org.jetbrains.kotlin.fir.types.constructClassLikeType
import org.jetbrains.kotlin.fir.types.isSubtypeOf
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.types.type
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.embeddings.types.nullableAny
import org.jetbrains.kotlin.formver.common.Immutability
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineCallable
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.properties.CustomGetter
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.isPure
import org.jetbrains.kotlin.formver.core.asPosition
import org.jetbrains.kotlin.formver.type.plugin.collectTails
import org.jetbrains.kotlin.formver.type.plugin.removeCast
import org.jetbrains.kotlin.formver.type.plugin.unwrapResolvedExpression
import org.jetbrains.kotlin.formver.uniqueness.plugin.isMarkedImmutable
import org.jetbrains.kotlin.formver.uniqueness.plugin.resolveImmutability
import org.jetbrains.kotlin.name.StandardClassIds

/** Whether [expression] denotes an immutable collection. */
fun StmtConversionContext.isImmutable(expression: FirExpression): Boolean =
    context(checkerContext) { expression.resolveImmutability() } == Immutability.Immutable

/** The value of [observer] for the immutable collection that is the first of [args]. */
internal fun StmtConversionContext.immutableObservation(
    observer: NonInlineCallable, args: List<ExpEmbedding>, source: KtSourceElement?,
): ExpEmbedding {
    val resolver = typeResolver
    val view = args.first().type.pretype as? ClassTypeEmbedding
    return RepresentationObserverCall(args, observer.callableType.returnType) { actuals ->
        val function = view?.let { resolver.observerBinding(it, observer.name) }?.functionName ?: observer.name
        resolver.immutableTwins.application(function, actuals, source.asPosition)
    }
}

private fun StmtConversionContext.isMutableCollection(type: ConeKotlinType): Boolean =
    type.isSubtypeOf(StandardClassIds.MutableCollection.constructClassLikeType(arrayOf(ConeStarProjection)), session) ||
            type.isSubtypeOf(StandardClassIds.MutableMap.constructClassLikeType(arrayOf(ConeStarProjection, ConeStarProjection)), session)

private fun StmtConversionContext.isMap(type: ConeKotlinType): Boolean =
    type.isSubtypeOf(StandardClassIds.Map.constructClassLikeType(arrayOf(ConeStarProjection, ConeStarProjection)), session)

/**
 * Assumes that the owned collection [owned] has the contents that the twins of its observers give for [immutable]. The
 * sequences are equal as references, so that a quantifier over the elements of one applies to the other.
 */
private fun StmtConversionContext.assumeSameContents(
    owned: ExpEmbedding, immutable: ExpEmbedding, map: Boolean, source: KtSourceElement?,
): List<ExpEmbedding> =
    contentSequences(owned, source, map, immutable = false).zip(contentSequences(immutable, source, map, immutable = true)) { left, right ->
        val reference = buildType { nullableAny() }
        InhaleDirect(WithPosition(EqCmp(left.withType(reference), right.withType(reference)), checkNotNull(source), specificationSnapshot = true))
    }

/**
 * [value], converted from [expression], where Kotlin expects [expected]. A fresh owned collection that reaches an
 * `@Immutable` place keeps its contents from there on.
 */
internal fun StmtConversionContext.frozenAt(expression: FirExpression, value: ExpEmbedding, expected: ConeKotlinType?): ExpEmbedding {
    if (expected?.isMarkedImmutable != true) return value
    val terminal = expression.unwrapResolvedExpression().removeCast()
    if (terminal.collectTails().any() || value.type.flags.nullable) return value
    if (context(checkerContext) { terminal.resolveImmutability() } != Immutability.Fresh) return value
    val map = isMap(expression.resolvedType)
    if (!hasCollectionIterationModels(map)) return value
    val fresh = freshAnonVar(value.type)
    return Block {
        add(Declare(fresh, value, targetOwned = true))
        addAll(assumeSameContents(fresh, fresh, map, expression.source))
        add(fresh)
    }
}

/**
 * Converts [access], a member or extension whose model owns its receiver, on an immutable [receiver]; `null` when the
 * receiver is not immutable or is cast to a mutable collection. A pure one reads the twin of its model. Any other gets
 * an owned collection with the same contents, since no function of a read-only collection modifies it.
 */
internal fun StmtConversionContext.convertImmutableMember(
    access: FirQualifiedAccessExpression, callee: FirCallableSymbol<*>, receiver: FirExpression,
): ExpEmbedding? {
    if (!isImmutable(receiver) || isMutableCollection(receiver.resolvedType)) return null
    val call = access as? FirFunctionCall
    val function = callee as? FirFunctionSymbol<*>
    if (call != null && function != null) {
        convertUnknownEqualityQuery(call, function)?.let { return it }
        registerKeyEquality(call)
    }
    val returnType = embedType(access.resolvedType)
    if (callee.isPure(session)) {
        val model = when (callee) {
            is FirPropertySymbol -> (embedProperty(callee).getter as? CustomGetter)?.getterMethod
            is FirFunctionSymbol<*> -> embedAnyFunction(callee) as? NonInlineCallable
            else -> null
        } ?: return null
        val operands = listOf(operandOf(access, receiver)) + call?.arguments.orEmpty().map { operandOf(access, it) }
        return evaluateOperands(operands).around { args ->
            immutableObservation(model, args, access.source).withNewTypeInvariants(returnType, typeResolver) { proven = true }
        }
    }
    val map = isMap(receiver.resolvedType)
    if (call == null || function == null || !hasCollectionIterationModels(map)) return null
    if (call.resolvedArgumentMapping?.values?.map { it.symbol }.orEmpty() != function.valueParameterSymbols) return null
    val immutable = declareAnonVar(embedType(receiver), convert(receiver))
    val copy = freshAnonVar(embedType(receiver))
    val arguments = evaluateOperands(call.arguments.map { operandOf(call, it) })
    return Block {
        add(immutable)
        add(Declare(copy, unconstrainedOwnedValue(copy.type), targetOwned = true))
        addAll(assumeSameContents(copy, immutable.variable, map, access.source))
        if (!map) receiver.resolvedType.typeArguments.singleOrNull()?.type?.let { element ->
            val elements = declareAnonVar(
                buildType { iterationSequence() },
                WithPosition(
                    collectionIterationSequence(immutable.variable, access.source, immutable = true),
                    checkNotNull(access.source), specificationSnapshot = true,
                ),
            )
            add(elements)
            add(assumeElementType(elements.variable, embedType(element)))
        }
        add(arguments.around { args -> insertCallAt(call, embedAnyFunction(function), listOf(copy) + args, returnType) })
    }
}
