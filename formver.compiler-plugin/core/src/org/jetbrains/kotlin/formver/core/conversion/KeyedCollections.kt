/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.resolve.fullyExpandedType
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.types.*
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.formver.common.CalleeModel
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.common.calleeModel
import org.jetbrains.kotlin.formver.common.externalSpecificationSymbol
import org.jetbrains.kotlin.formver.common.hasUserModel
import org.jetbrains.kotlin.formver.common.externalSpecifications
import org.jetbrains.kotlin.formver.core.embeddings.callables.insertCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.locality.plugin.isMutableMapGetOrPut
import org.jetbrains.kotlin.formver.uniqueness.plugin.OperandMode
import org.jetbrains.kotlin.formver.uniqueness.plugin.accessorCallProperty
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.StandardClassIds
import org.jetbrains.kotlin.types.AbstractTypeChecker

private val modelPackage = FqName("org.jetbrains.kotlin.formver.external.collections")
private val hasFixedEqualityId = CallableId(modelPackage, Name.identifier("hasFixedEquality"))
private val fixedUnequalId = CallableId(modelPackage, Name.identifier("fixedUnequal"))
private val knownUnequalId = CallableId(modelPackage, Name.identifier("knownUnequal"))
private val equalsItselfId = CallableId(modelPackage, Name.identifier("equalsItself"))

/** The library functions that build a copy by hashing the elements or keys of the receiver again, with the class of the receiver. */
private val rehashingCopies = mapOf("plus" to StandardClassIds.Set, "minus" to StandardClassIds.Set, "mapValues" to StandardClassIds.Map)
    .mapKeys { CallableId(FqName("kotlin.collections"), Name.identifier(it.key)) }

/**
 * Registers the key or element type of the mutable map or set that [call] is made on, and the types of the arguments;
 * see [registerFixedEquality]. For a call of one of [rehashingCopies] it registers them for a read-only map or set too,
 * and also their generated `equals`; see [registerGeneratedEquality].
 */
internal fun StmtConversionContext.registerKeyEquality(call: FirFunctionCall) {
    registerCopiedElementEquality(call)
    val receiver = (call.dispatchReceiver ?: call.extensionReceiver)?.resolvedType ?: return
    val keys = listOf(StandardClassIds.MutableMap, StandardClassIds.MutableSet).flatMap { firstTypeArguments(receiver, it) }
    if (keys.isEmpty()) return
    keys.forEach { registerFixedEquality(it) }
    call.arguments.forEach { registerFixedEquality(it.resolvedType) }
}

/** The first type argument of each supertype of [type] that is an instance of [cls]. */
private fun StmtConversionContext.firstTypeArguments(type: ConeKotlinType, cls: ClassId): List<ConeKotlinType> {
    val state = session.typeContext.newTypeCheckerState(errorTypesEqualToAnything = false, stubTypesEqualToAnything = false)
    return AbstractTypeChecker.findCorrespondingSupertypes(state, type.fullyExpandedType(session).lowerBoundIfFlexible(), cls.toLookupTag())
        .mapNotNull { (it as ConeKotlinType).typeArguments.first().type }
}

private fun StmtConversionContext.registerCopiedElementEquality(call: FirFunctionCall) {
    for (type in rehashedTypes(call) + if (call.copiedClass() != null) call.arguments.map { it.resolvedType } else emptyList()) {
        registerFixedEquality(type)
        registerGeneratedEquality(type)
    }
}

private fun FirFunctionCall.copiedClass(): ClassId? {
    val symbol = toResolvedCallableSymbol() ?: return null
    return rehashingCopies[symbol.callableId]?.takeIf { symbol.resolvedReceiverTypeRef?.coneType?.classId == it }
}

/** The static types of the elements or keys of the receiver of [call], a call of one of [rehashingCopies]; empty for any other call. */
private fun StmtConversionContext.rehashedTypes(call: FirFunctionCall): List<ConeKotlinType> {
    val cls = call.copiedClass() ?: return emptyList()
    return call.extensionReceiver?.let { firstTypeArguments(it.resolvedType, cls) }.orEmpty()
}

/**
 * Assumes, for a [call] of one of [rehashingCopies] with a bundled model, that the elements or keys of its receiver, the
 * owned collection [copied], have their static type; see [assumeElementType]. Empty for any other call.
 */
internal fun StmtConversionContext.assumeRehashedTypes(
    call: FirFunctionCall, symbol: FirFunctionSymbol<*>, copied: ExpEmbedding,
): List<ExpEmbedding> {
    if (symbol.calleeModel(session) != CalleeModel.BUNDLED) return emptyList()
    val map = call.copiedClass() == StandardClassIds.Map
    return rehashedTypes(call).flatMap { type ->
        val contents = declareAnonVar(
            buildType { iterationSequence() },
            WithPosition(rehashedSequence(copied, call.source, map), checkNotNull(call.source), specificationSnapshot = true),
        )
        listOf(contents, assumeElementType(contents.variable, embedType(type)))
    }
}

private val equalityQueries: Set<CallableId> = listOf(
    "Collection.contains", "List.contains", "List.indexOf", "Set.contains",
    "Map.containsKey", "Map.containsValue", "Map.get",
    "ArrayDeque.contains", "ArrayDeque.indexOf", "ArrayDeque.lastIndexOf",
).map { CallableId(ClassId.topLevel(FqName("kotlin.collections.${it.substringBefore('.')}")), Name.identifier(it.substringAfter('.'))) }.toSet()

/**
 * Converts a [call] with a bundled model that searches a collection for a value whose static type does not have known equality; see
 * [hasKnownEquality]. The search calls the value's `equals`, so it may throw or run code of the program, its result is
 * arbitrary, and a specification cannot contain it. Any other search registers its argument with
 * [registerFixedEquality], and this function returns `null` for it.
 */
internal fun StmtConversionContext.convertUnknownEqualityQuery(call: FirFunctionCall, symbol: FirFunctionSymbol<*>): ExpEmbedding? {
    if (symbol.unwrapFakeOverrides().callableId !in equalityQueries) return null
    if (symbol.calleeModel(session) != CalleeModel.BUNDLED) return null
    val query = call.arguments.singleOrNull() ?: return null
    if (hasKnownEquality(query.resolvedType)) {
        registerFixedEquality(query.resolvedType)
        return null
    }
    val receiver = call.dispatchReceiver ?: return null
    val operands = evaluateOperands(listOf(operandOf(call, receiver), operandOf(call, query)))
    return operands.around { unknownEqualitySearch(call, symbol, it, embedType(call.resolvedType)) }
}

/**
 * The search [symbol] that [call] makes with [values], its receiver and the value it looks for: it may keep that value, throw or
 * change shared state, and gives a value of [type] of which nothing is known. With [indexesReceiver], the receiver is an array
 * and the result is -1 or an index of it. With no values, the caller has evaluated them and still owns what it owned.
 */
internal fun StmtConversionContext.unknownEqualitySearch(
    call: FirFunctionCall, symbol: FirFunctionSymbol<*>, values: List<ExpEmbedding>, type: TypeEmbedding,
    indexesReceiver: Boolean = false,
): ExpEmbedding {
    val indexedArray = values.firstOrNull().takeIf { indexesReceiver }
    val checked = values.takeIf { it.isNotEmpty() }?.let { checkedModes(call, call.writtenOperands(symbol)) }
    val rules = unshownCalleeModes(values.size)
    val passed = values.mapIndexed { index, value -> InvocationOperand(value, checked?.get(index) ?: rules[index]) }
    val search = invokeUnmodelled(
        InvocationTarget.Unmodelled(Effect.Unknown, mayWrite = true),
        if (indexedArray == null) passed else passed.drop(1),
        exceptionalExit(KotlinCondition.ExceptionSource.UNSPECIFIED_CALL, Effect.Unknown, symbol).takeIf { mayThrow() },
    )
    val effects = listOfNotNull(indexedArray) + search
    val rejection = UnsupportedFeatureException(call.source, "search for a value whose `equals` may change or is not known")
    return OpaqueExpression(effects, type, rejection, indexedArray) {
        reportOpaqueCall(call.source, symbol, KotlinCondition.OpaqueReason.UNKNOWN_EQUALITY)
    }
}

/** Converts a call of an equality test of the bundled specifications, such as `hasFixedEquality`; `null` for any other call. */
internal fun StmtConversionContext.convertFixedEqualityTest(call: FirFunctionCall): ExpEmbedding? {
    val symbol = call.toResolvedCallableSymbol() ?: return null
    val generated = when (symbol.callableId) {
        hasFixedEqualityId, fixedUnequalId -> false
        equalsItselfId, knownUnequalId -> true
        else -> return null
    }
    if (session.externalSpecifications?.isSpecificationDeclaration(symbol) != true) return null
    return evaluateOperands(call.arguments.map { operandOf(call, it) }).around { operands ->
        FixedEqualityTest(operands.first(), operands.getOrNull(1), generated)
    }
}

/**
 * Converts `map.getOrPut(key) { ... }` on an owned [MutableMap] to the body of the library function: a `get`, and when
 * that gives null the lambda inlined and a `put`. The bundled `get` gives an arbitrary value when the static type of the
 * key does not have known equality; see [hasKnownEquality]. The receiver must be read from `this`, parameters and `val`s without
 * accessor code; `null` for any other receiver or call, and when a model of `getOrPut` that the user supplies has a specification.
 */
internal fun StmtConversionContext.convertGetOrPut(call: FirFunctionCall): ExpEmbedding? {
    if (!call.isMutableMapGetOrPut() || hasUserSpecification(call)) return null
    val receiver = call.extensionReceiver?.takeIf { it.isFixedPath(session) && ownsReceiverBefore(call, it) } ?: return null
    val get = modelledMember(StandardClassIds.Map, "get") ?: return null
    val put = modelledMember(StandardClassIds.MutableMap, "put") ?: return null
    val arguments = call.resolvedArgumentMapping?.entries?.associate { (argument, parameter) -> parameter.name.asString() to argument }
        ?: return null
    val lambda = lambdaArgument(arguments.getValue("defaultValue")) ?: return null
    val type = embedType(call.resolvedType)
    val keyArgument = arguments.getValue("key")
    val operands = evaluateOperands(listOf(operandOf(call, receiver), operandOf(call, keyArgument)))
    executionAudit.evaluate(arguments.getValue("defaultValue"))
    return operands.around { (map, keyValue) ->
        val key = declareAnonVar(keyValue.type, keyValue)
        withCallSite(call) {
            val present =
                if (get.calleeModel(session) != CalleeModel.BUNDLED || hasKnownEquality(keyArgument.resolvedType))
                    embedAnyFunction(get).insertCall(listOf(map, key.variable), this, type.getNullable())
                else unknownEqualitySearch(call, get, emptyList(), type.getNullable())
            val found = declareAnonVar(present.type, present)
            val default = lambda.insertCall(emptyList(), this, type)
            val value = declareAnonVar(type, default)
            val store = embedAnyFunction(put).insertCall(listOf(map, key.variable, value.variable), this, type.getNullable())
            blockOf(
                key, found,
                If(EqCmp(found.variable, NullLit), blockOf(value, store, value.variable), found.variable.withType(type), type),
            )
        }
    }
}

private fun StmtConversionContext.hasUserSpecification(call: FirFunctionCall): Boolean {
    val symbol = call.toResolvedCallableSymbol() as? FirFunctionSymbol<*> ?: return false
    return symbol.hasUserModel(session) &&
            symbol.externalSpecificationSymbol(session).checkedSpecification(session, checkerContext) != null
}

private fun FirExpression.isFixedPath(session: FirSession): Boolean = when (this) {
    is FirThisReceiverExpression -> true
    is FirPropertyAccessExpression -> when (val symbol = toResolvedCallableSymbol()) {
        is FirValueParameterSymbol -> true
        is FirPropertySymbol -> symbol.isVal && !symbol.hasDelegate && accessorCallProperty(session) == null &&
                dispatchReceiver?.isFixedPath(session) != false
        else -> false
    }
    else -> false
}

@OptIn(DirectDeclarationsAccess::class)
private fun StmtConversionContext.modelledMember(target: ClassId, name: String): FirNamedFunctionSymbol? {
    val bound = session.symbolProvider.getClassLikeSymbolByClassId(target) as? FirRegularClassSymbol ?: return null
    if (session.externalSpecifications?.modelClass(bound) == null) return null
    return bound.declarationSymbols.filterIsInstance<FirNamedFunctionSymbol>().single { it.name.asString() == name }
        .takeIf { it.calleeModel(session) != CalleeModel.NONE }
}
