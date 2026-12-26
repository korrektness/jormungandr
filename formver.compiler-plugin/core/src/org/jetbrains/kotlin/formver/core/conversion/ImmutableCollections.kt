/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirSafeCallExpression
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.ConeStarProjection
import org.jetbrains.kotlin.fir.types.constructClassLikeType
import org.jetbrains.kotlin.fir.types.isNothingOrNullableNothing
import org.jetbrains.kotlin.fir.types.isSubtypeOf
import org.jetbrains.kotlin.fir.types.renderReadable
import org.jetbrains.kotlin.fir.types.typeContext
import org.jetbrains.kotlin.fir.types.withNullability
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.types.type
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.embeddings.types.nullableAny
import org.jetbrains.kotlin.formver.common.Immutability
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineCallable
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.properties.CustomGetter
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.isPure
import org.jetbrains.kotlin.formver.core.asPosition
import org.jetbrains.kotlin.formver.core.contextAndExplicitArguments
import org.jetbrains.kotlin.formver.intrinsics.plugin.isCollectionLoop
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
    resolver.recordPureArguments(observer.name, args)
    return RepresentationObserverCall(args, observer.callableType.returnType, observer) { actuals ->
        val function = view?.let { resolver.observerBinding(it, observer.name) }?.functionName ?: observer.name
        resolver.immutableTwins.application(function, actuals, source.asPosition)
    }
}

private fun StmtConversionContext.isMutableCollection(type: ConeKotlinType): Boolean =
    type.isSubtypeOf(StandardClassIds.MutableCollection.constructClassLikeType(arrayOf(ConeStarProjection)), session) ||
            type.isSubtypeOf(StandardClassIds.MutableMap.constructClassLikeType(arrayOf(ConeStarProjection, ConeStarProjection)), session)

private val writableViewClasses = listOf(
    StandardClassIds.MutableIterable to 1, StandardClassIds.MutableMap to 2,
    StandardClassIds.MutableIterator to 1, StandardClassIds.MutableMapEntry to 2,
)

private fun StmtConversionContext.isWritableView(type: ConeKotlinType): Boolean = !type.isNothingOrNullableNothing && writableViewClasses.any { (classId, arity) ->
    type.withNullability(nullable = false, session.typeContext)
        .isSubtypeOf(classId.constructClassLikeType(Array(arity) { ConeStarProjection }), session)
}

/**
 * Rejects [cast], which gives a value of type [from] the type [to], when [to] is a mutable collection, map, iterator or map entry
 * type and [from] is not. The value may be a view of an object whose owner the write does not reach.
 */
internal fun StmtConversionContext.rejectCastToWritableView(cast: FirExpression, from: ConeKotlinType, to: ConeKotlinType) {
    if (isWritableView(to) && !isWritableView(from)) throw UnsupportedFeatureException(
        cast.source, "cast from `${from.renderReadable()}` to the mutable type `${to.renderReadable()}`",
    )
}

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
 * Registers each call that gives [expression] a fresh owned collection, where Kotlin expects [expected]. Such a
 * collection keeps its contents from there on when [expected] is `@Immutable`; see [frozenResult].
 */
internal fun StmtConversionContext.freezeAt(expression: FirExpression, expected: ConeKotlinType?) {
    if (expected?.isMarkedImmutable != true) return
    val terminal = expression.unwrapResolvedExpression().removeCast()
    val tails = terminal.collectTails().toList()
    if (tails.isNotEmpty()) return tails.forEach { freezeAt(it, expected) }
    if (terminal is FirSafeCallExpression) return (terminal.selector as? FirExpression)?.let { freezeAt(it, expected) } ?: Unit
    if (terminal is FirFunctionCall && context(checkerContext) { terminal.resolveImmutability() } == Immutability.Fresh) {
        typeResolver.frozenCalls += terminal
    }
}

/** [value], the result of [call], with its contents given to the twins of its observers when [freezeAt] registered [call]. */
internal fun StmtConversionContext.frozenResult(call: FirFunctionCall, value: ExpEmbedding): ExpEmbedding {
    val map = isMap(call.resolvedType)
    if (call !in typeResolver.frozenCalls || !hasCollectionIterationModels(map)) return value
    val fresh = freshAnonVar(value.type)
    val collection = fresh.withType(value.type.getNonNullable())
    val assumptions = assumeSameContents(collection, collection, map, call.source).toBlock()
    return Block {
        add(Declare(fresh, value, targetOwned = true))
        add(if (value.type.flags.nullable) If(NeCmp(fresh, NullLit), assumptions, UnitLit, buildType { unit() }) else assumptions)
        add(fresh)
    }
}

/**
 * Converts [access], a member or extension whose model owns its receiver, on an immutable [receiver]; `null` when the
 * receiver is not immutable or is cast to a mutable collection. A pure one reads the twin of its model, and a collection
 * template iterates the immutable collection itself. Any other gets an owned collection with the same contents, since no
 * function of a read-only collection modifies it.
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
        if (call.isCollectionLoop(session)) convertStdlibHof(call)?.let { return it }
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
            immutableObservation(model, args, access.source).withNewTypeInvariants(returnType) { proven = true }
        }
    }
    if (call == null || function == null || !hasCollectionIterationModels(isMap(receiver.resolvedType))) return null
    if (call.resolvedArgumentMapping?.values?.map { it.symbol }.orEmpty() != function.valueParameterSymbols) return null
    val operands = evaluateOperands(
        listOf(operandOf(call, receiver)) + call.contextAndExplicitArguments.map { operandOf(call, it) },
    )
    return operands.around { values -> copyThenCall(access, call, function, receiver, values, returnType) }
}

private fun StmtConversionContext.copyThenCall(
    access: FirQualifiedAccessExpression, call: FirFunctionCall, function: FirFunctionSymbol<*>, receiver: FirExpression,
    values: List<ExpEmbedding>, returnType: TypeEmbedding,
): ExpEmbedding {
    val map = isMap(receiver.resolvedType)
    val immutable = declareAnonVar(embedType(receiver), values.first())
    val copy = freshAnonVar(embedType(receiver))
    return Block {
        add(immutable)
        add(Declare(copy, unconstrainedOwnedValue(copy.type), targetOwned = true))
        addAll(assumeSameContents(copy, immutable.variable, map, access.source))
        if (map) addAll(assumeRehashedTypes(call, function, copy))
        else receiver.resolvedType.typeArguments.singleOrNull()?.type?.let { element ->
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
        add(insertCallAt(
            call, embedAnyFunction(function), listOf(copy) + values.drop(1), returnType,
            listOf(null) + call.writtenOperands().drop(1),
        ))
    }
}
