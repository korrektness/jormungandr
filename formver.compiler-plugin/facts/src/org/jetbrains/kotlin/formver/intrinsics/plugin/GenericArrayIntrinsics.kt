/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.intrinsics.plugin

import org.jetbrains.kotlin.formver.common.hasUserModel
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirReceiverParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name

private val arrayClassId = ClassId.topLevel(FqName("kotlin.Array"))
val genericArrayGetId = CallableId(arrayClassId, Name.identifier("get"))
private val genericArraySetId = CallableId(arrayClassId, Name.identifier("set"))

/** Whether [this] call is the `get` or `set` of `Array` without a user's external model. */
fun FirFunctionCall.isGenericArrayElementAccess(session: FirSession): Boolean {
    val symbol = toResolvedCallableSymbol() ?: return false
    return (symbol.callableId == genericArrayGetId || symbol.callableId == genericArraySetId) && !symbol.hasUserModel(session)
}

/** Whether [this] call is the `set` of `Array` without a user's external model. */
fun FirFunctionCall.isGenericArraySet(session: FirSession): Boolean =
    isGenericArrayElementAccess(session) && toResolvedCallableSymbol()?.callableId == genericArraySetId

enum class ArrayBulk { CopyInto, Fill, CopyOf, CopyOfRange }

fun FirFunctionCall.arrayBulk(session: FirSession): ArrayBulk? = toResolvedCallableSymbol()?.arrayBulk(session)

private val bulkPrimitiveArrayClassIds =
    setOf(intArrayClassId, byteArrayClassId, shortArrayClassId, charArrayClassId, longArrayClassId)

/**
 * The modelled stdlib bulk operation: `copyInto`, `fill`, `copyOf()` and `copyOf(newSize)` on `Array<T>` and on signed
 * primitive arrays, and on the latter also `copyOfRange`. `null` for one with a user's external model.
 */
fun FirCallableSymbol<*>.arrayBulk(session: FirSession): ArrayBulk? {
    if (callableId?.packageName != FqName("kotlin.collections") || callableId?.className != null) return null
    val receiver = resolvedReceiverTypeRef?.coneType?.classId
    val isPrimitive = receiver in bulkPrimitiveArrayClassIds
    if (receiver != arrayClassId && !isPrimitive || hasUserModel(session)) return null
    return when (callableId?.callableName?.asString()) {
        "copyInto" -> ArrayBulk.CopyInto
        "fill" -> ArrayBulk.Fill
        "copyOf" -> ArrayBulk.CopyOf.takeIf {
            (this as? FirFunctionSymbol<*>)?.valueParameterSymbols?.all { it.name.asString() == "newSize" } == true
        }
        "copyOfRange" -> ArrayBulk.CopyOfRange.takeIf { isPrimitive }
        else -> null
    }
}

/**
 * The modelled searches of an array for a value, `contains` and `indexOf` on `Array<T>` and on signed primitive arrays,
 * without a user's external model.
 */
enum class ArraySearchKind { Contains, IndexOf }

fun FirCallableSymbol<*>.arraySearch(session: FirSession): ArraySearchKind? {
    if (callableId?.packageName != FqName("kotlin.collections") || callableId?.className != null) return null
    val receiver = resolvedReceiverTypeRef?.coneType?.classId
    if (receiver != arrayClassId && receiver !in bulkPrimitiveArrayClassIds || hasUserModel(session)) return null
    return when (callableId?.callableName?.asString()) {
        "contains" -> ArraySearchKind.Contains
        "indexOf" -> ArraySearchKind.IndexOf
        else -> null
    }
}

/** A search reads the elements without retaining the array. */
fun FirReceiverParameterSymbol.isArraySearchReceiver(session: FirSession): Boolean =
    (containingDeclarationSymbol as? FirCallableSymbol<*>)?.arraySearch(session) != null

fun FirReceiverParameterSymbol.isArrayBulkReceiver(session: FirSession): Boolean =
    (containingDeclarationSymbol as? FirCallableSymbol<*>)?.arrayBulk(session) != null

/** Array.lastIndex reads the immutable length without retaining its receiver. */
fun FirReceiverParameterSymbol.isGenericArrayLastIndexReceiver(session: FirSession): Boolean {
    val symbol = containingDeclarationSymbol as? FirCallableSymbol<*> ?: return false
    return symbol.callableId == CallableId(FqName("kotlin.collections"), Name.identifier("lastIndex")) &&
            symbol.resolvedReceiverTypeRef?.coneType?.classId == arrayClassId && !symbol.hasUserModel(session)
}

/** `indices` of an `Array` or a modelled primitive array reads the immutable size without retaining its receiver. */
fun FirReceiverParameterSymbol.isArrayIndicesReceiver(session: FirSession): Boolean {
    val symbol = containingDeclarationSymbol as? FirCallableSymbol<*> ?: return false
    return symbol.callableId == CallableId(FqName("kotlin.collections"), Name.identifier("indices")) &&
            symbol.resolvedReceiverTypeRef?.coneType?.classId.let { it == arrayClassId || it in primitiveArrayClassIds } &&
            !symbol.hasUserModel(session)
}

fun FirValueParameterSymbol.isArrayCopyDestination(session: FirSession): Boolean =
    name.asString() == "destination" &&
            (containingDeclarationSymbol as? FirCallableSymbol<*>)?.arrayBulk(session) == ArrayBulk.CopyInto

/** The destination is also the result of copyInto, so assigning the result moves that path. */
fun FirExpression.aliasedArrayCopyDestination(session: FirSession): FirExpression? =
    (this as? FirFunctionCall)?.takeIf { it.arrayBulk(session) == ArrayBulk.CopyInto }
        ?.resolvedArgumentMapping?.entries?.single { it.value.name.asString() == "destination" }?.key

/** Whether this is a modelled copy that returns fresh storage. */
fun FirCallableSymbol<*>.isArrayCopyFactory(session: FirSession): Boolean =
    arrayBulk(session).let { it == ArrayBulk.CopyOf || it == ArrayBulk.CopyOfRange }

/** These factories return fresh storage, including a zero-length array. */
fun FirCallableSymbol<*>.isGenericArrayFactory(session: FirSession): Boolean = callableId.let {
    it?.packageName == FqName("kotlin") && it.className == null &&
            it.callableName.asString() in setOf("arrayOfNulls", "emptyArray") && !hasUserModel(session)
}
