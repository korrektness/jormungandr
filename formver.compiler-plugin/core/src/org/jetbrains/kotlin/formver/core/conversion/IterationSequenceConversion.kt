/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.types.ConeStarProjection
import org.jetbrains.kotlin.fir.types.constructClassLikeType
import org.jetbrains.kotlin.fir.types.isSubtypeOf
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.expressions.FirSpreadArgumentExpression
import org.jetbrains.kotlin.fir.expressions.FirVarargArgumentsExpression
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineCallable
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.IterationSequenceAppend
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.IterationSequenceDrop
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.IterationSequenceTake
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.formver.common.externalSpecifications
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType

private val annotationPackage = FqName("org.jetbrains.kotlin.formver.plugin")

/** The classes whose size is an `Int`, with their numbers of type parameters. */
private val intSizedIterables = listOf("kotlin.collections.Collection" to 1, "kotlin.collections.Map" to 2)

/** Whether [receiver] is a Collection or a Map, whose `size` is its element count. */
fun StmtConversionContext.isIntSized(receiver: FirExpression): Boolean = intSizedIterables.any { (name, arity) ->
    val type = ClassId.topLevel(FqName(name)).constructClassLikeType(Array(arity) { ConeStarProjection })
    receiver.resolvedType.isSubtypeOf(type, session)
}

/**
 * Rejects iterating [receiver] unless it is a Collection or a Map. An observer's size is an `Int`, which the element
 * count of another Iterable need not be.
 */
fun StmtConversionContext.requireIntSizedIteration(receiver: FirExpression) {
    if (!isIntSized(receiver)) throw UnsupportedFeatureException(receiver.source, "iteration over an Iterable that is not a Collection")
}

/**
 * The external-specification model of `Map` when [map] holds, else of `Iterable`, or null when no loaded specification
 * binds one.
 */
private fun StmtConversionContext.collectionIterationModel(map: Boolean): FirRegularClassSymbol? =
    collectionIterationTarget(map)?.let { session.externalSpecifications?.modelClass(it) }

private fun StmtConversionContext.collectionIterationTarget(map: Boolean): FirRegularClassSymbol? {
    val id = ClassId.topLevel(FqName(if (map) "kotlin.collections.Map" else "kotlin.collections.Iterable"))
    return session.symbolProvider.getClassLikeSymbolByClassId(id) as? FirRegularClassSymbol
}

/**
 * Whether the trusted collection view that a collection template needs is available: that of `Iterable`, which builder
 * results use, and that of `Map` too when [map] holds.
 */
fun StmtConversionContext.hasCollectionIterationModels(map: Boolean): Boolean =
    collectionIterationModel(map = false) != null && (!map || collectionIterationModel(map = true) != null)

/** Reads the abstract observer from the trusted collection view; the call at [source] needs that view. */
fun StmtConversionContext.collectionIterationSequence(
    receiver: ExpEmbedding, source: KtSourceElement?, map: Boolean = false, immutable: Boolean = false,
): ExpEmbedding = readSequence(iterationObserver(map, "iterationSequence", source), receiver, source, immutable)

/** Reads the sequence of the values of a map from the trusted collection view, in the order of its entries; the call at [source] needs that view. */
internal fun StmtConversionContext.mapValuesSequence(receiver: ExpEmbedding, source: KtSourceElement?, immutable: Boolean): ExpEmbedding =
    readSequence(iterationObserver(map = true, "valuesSequence", source), receiver, source, immutable)

/** Reads the sequence of the values that hashing [receiver] again uses: the keys of a map, or the elements of a set. */
internal fun StmtConversionContext.rehashedSequence(receiver: ExpEmbedding, source: KtSourceElement?, map: Boolean): ExpEmbedding =
    readSequence(iterationObserver(map, if (map) "keysSequence" else "iterationSequence", source), receiver, source, immutable = false)

/** The sequences that determine the contents of an iterated value: its elements, or the keys, values and entries when [map] holds. */
internal fun StmtConversionContext.contentSequences(
    receiver: ExpEmbedding, source: KtSourceElement?, map: Boolean, immutable: Boolean,
): List<ExpEmbedding> = (if (map) listOf("entriesSequence", "keysSequence", "valuesSequence") else listOf("iterationSequence"))
    .map { readSequence(iterationObserver(map, it, source), receiver, source, immutable) }

@OptIn(DirectDeclarationsAccess::class)
private fun StmtConversionContext.iterationObserver(map: Boolean, name: String, source: KtSourceElement?): FirNamedFunctionSymbol {
    val model = collectionIterationModel(map)
        ?: throw UnsupportedFeatureException(source, "collection iteration without the bundled collection specifications")
    trust.recordBinding(collectionIterationTarget(map)!!)
    return model.declarationSymbols.filterIsInstance<FirNamedFunctionSymbol>().single { it.name.asString() == name }
}

private fun StmtConversionContext.readSequence(
    observer: FirNamedFunctionSymbol, receiver: ExpEmbedding, source: KtSourceElement?, immutable: Boolean,
): ExpEmbedding {
    typeResolver.markIterationSequenceUsed()
    val function = embedAnyFunction(observer)
    val read = if (immutable) immutableObservation(function as NonInlineCallable, listOf(receiver), source)
    else function.insertCall(listOf(receiver), this)
    return read.withType(buildType { iterationSequence() })
}

fun StmtConversionContext.convertIterationSequenceIntrinsic(call: FirFunctionCall): ExpEmbedding? {
    val id = call.toResolvedCallableSymbol()?.callableId ?: return null
    if (id.packageName != annotationPackage) return null
    if (id.className == null && id.callableName.asString() == "iterationSequenceOf") {
        embedType(call)
        val elements = call.arguments.flatMap { if (it is FirVarargArgumentsExpression) it.arguments else listOf(it) }
        elements.firstOrNull { it is FirSpreadArgumentExpression }?.let {
            throw UnsupportedFeatureException(it.source, "spread argument to `iterationSequenceOf`")
        }
        return evaluateOperands(elements.map { operand(it, null) }).around { IterationSequenceOf(it) }
    }
    if (id.className == null && id.callableName.asString() == "iterationSequence") {
        embedType(call)
        val map = (call.toResolvedCallableSymbol() as FirFunctionSymbol<*>)
            .valueParameterSymbols.single().resolvedReturnType.classId == ClassId.topLevel(FqName("kotlin.collections.Map"))
        val collection = call.arguments.single()
        requireIntSizedIteration(collection)
        return evaluateOperands(listOf(operandOf(call, collection))).around { (value) ->
            collectionIterationSequence(value, call.source, map, immutable = isImmutable(collection))
        }
    }
    if (id.className?.asString() != "IterationSequence") return null
    val member: (ExpEmbedding, ExpEmbedding) -> ExpEmbedding = when (id.callableName.asString()) {
        "get" -> { receiver, argument ->
            IterationSequenceGet(receiver, argument, embedType(call)).let { value ->
                if (signature.isPure || typeResolver.classLawExpansion != null) typedElement(value)
                else value.withInvariants { proven = true; collectionElement = true }
            }
        }
        "take" -> { receiver, argument -> IterationSequenceTake(receiver, argument) }
        "drop" -> { receiver, argument -> IterationSequenceDrop(receiver, argument) }
        "plus" -> { receiver, argument -> IterationSequenceAppend(receiver, argument) }
        "contains" -> { receiver, argument -> IterationSequenceContains(receiver, argument) }
        else -> return null
    }
    return evaluateInOrder(listOf(operandOf(call, call.dispatchReceiver!!), operandOf(call, call.arguments.single())))
        .around { (receiver, argument) -> member(receiver, argument) }
}

/** The element [value] with the static type of its collection, as a pure expression. */
private fun StmtConversionContext.typedElement(value: ExpEmbedding): ExpEmbedding {
    if (!typeResolver.canProjectCollectionElement(value.type)) return value
    typeResolver.collectionElementTypes.add(value.type)
    return RepresentationObserverCall(listOf(value), value.type) { (element) ->
        RuntimeTypeDomain.typedCollectionElement(element, value.type.runtimeType)
    }
}
