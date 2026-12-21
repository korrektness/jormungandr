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
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.types.*
import org.jetbrains.kotlin.formver.common.externalSpecifications
import org.jetbrains.kotlin.formver.common.isLibraryDeclaration
import org.jetbrains.kotlin.formver.core.embeddings.callables.insertCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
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
private val getOrPutId = CallableId(FqName("kotlin.collections"), Name.identifier("getOrPut"))

/**
 * Registers the key or element type of the mutable map or set that [call] is made on, and the types of the arguments;
 * see [registerFixedEquality].
 */
internal fun StmtConversionContext.registerKeyEquality(call: FirFunctionCall) {
    val receiver = (call.dispatchReceiver ?: call.extensionReceiver)?.resolvedType ?: return
    val state = session.typeContext.newTypeCheckerState(errorTypesEqualToAnything = false, stubTypesEqualToAnything = false)
    val collections = listOf(StandardClassIds.MutableMap, StandardClassIds.MutableSet).flatMap {
        AbstractTypeChecker.findCorrespondingSupertypes(
            state, receiver.fullyExpandedType(session).lowerBoundIfFlexible(), it.toLookupTag(),
        )
    }
    if (collections.isEmpty()) return
    collections.forEach { type -> (type as ConeKotlinType).typeArguments.first().type?.let { registerFixedEquality(it) } }
    call.arguments.forEach { registerFixedEquality(it.resolvedType) }
}

/** Converts a call of `hasFixedEquality` or `fixedUnequal` of the bundled specifications; `null` for any other call. */
internal fun StmtConversionContext.convertFixedEqualityTest(call: FirFunctionCall): ExpEmbedding? {
    val symbol = call.toResolvedCallableSymbol() ?: return null
    if (symbol.callableId != hasFixedEqualityId && symbol.callableId != fixedUnequalId) return null
    if (session.externalSpecifications?.isSpecificationDeclaration(symbol) != true) return null
    val operands = call.arguments.map(::convert)
    return FixedEqualityTest(operands.first(), operands.getOrNull(1))
}

/**
 * Converts `map.getOrPut(key) { ... }` on an owned [MutableMap] to the body of the library function: a `get`, and when
 * that gives null the lambda inlined and a `put`. The receiver must be read from `this`, parameters and `val`s without
 * accessor code; `null` for any other receiver or call.
 */
internal fun StmtConversionContext.convertGetOrPut(call: FirFunctionCall): ExpEmbedding? {
    if (!call.isMutableMapGetOrPut()) return null
    val receiver = call.extensionReceiver?.takeIf { it.isFixedPath(session) && ownsReceiverBefore(call, it) } ?: return null
    val get = modelledMember(StandardClassIds.Map, "get") ?: return null
    val put = modelledMember(StandardClassIds.MutableMap, "put") ?: return null
    val arguments = call.resolvedArgumentMapping?.entries?.associate { (argument, parameter) -> parameter.name.asString() to argument }
        ?: return null
    val lambda = lambdaArgument(arguments.getValue("defaultValue")) ?: return null
    val type = embedType(call.resolvedType)
    val map = convert(receiver)
    val key = convertArgumentOf(call, arguments.getValue("key")).let { declareAnonVar(it.type, it) }
    return withCallSite(call) {
        val present = embedAnyFunction(get).insertCall(listOf(map, key.variable), this, type.getNullable())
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

private fun FirFunctionCall.isMutableMapGetOrPut(): Boolean {
    val symbol = toResolvedCallableSymbol() ?: return false
    return symbol.callableId == getOrPutId && symbol.isLibraryDeclaration() &&
            symbol.resolvedReceiverTypeRef?.coneType?.classId == StandardClassIds.MutableMap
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
}
