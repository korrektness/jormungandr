/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.intrinsics.plugin

import org.jetbrains.kotlin.formver.common.hasUserModel
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name

val intArrayClassId = ClassId.topLevel(FqName("kotlin.IntArray"))
val byteArrayClassId = ClassId.topLevel(FqName("kotlin.ByteArray"))
val shortArrayClassId = ClassId.topLevel(FqName("kotlin.ShortArray"))
val charArrayClassId = ClassId.topLevel(FqName("kotlin.CharArray"))
val longArrayClassId = ClassId.topLevel(FqName("kotlin.LongArray"))
val uByteArrayClassId = ClassId.topLevel(FqName("kotlin.UByteArray"))
val uShortArrayClassId = ClassId.topLevel(FqName("kotlin.UShortArray"))
val uIntArrayClassId = ClassId.topLevel(FqName("kotlin.UIntArray"))
val uLongArrayClassId = ClassId.topLevel(FqName("kotlin.ULongArray"))

/** The primitive array classes with an element model. */
val primitiveArrayClassIds = setOf(
    intArrayClassId, byteArrayClassId, shortArrayClassId, charArrayClassId, longArrayClassId,
    uByteArrayClassId, uShortArrayClassId, uIntArrayClassId, uLongArrayClassId,
)

private val getName = Name.identifier("get")
private val setName = Name.identifier("set")
private val sizeName = Name.identifier("size")

/** Whether [this] callable is the `get` of a modelled primitive array class. */
fun CallableId.isPrimitiveArrayGet(): Boolean = classId in primitiveArrayClassIds && callableName == getName

/** Whether [this] callable is the `size` of a modelled primitive array class. */
fun CallableId.isPrimitiveArraySize(): Boolean = classId in primitiveArrayClassIds && callableName == sizeName

/**
 * Whether [this] property is the `size` of a modelled primitive array class without a user's external model. A read of it is intrinsic,
 * whatever getter the library declares: it moves nothing, runs no code of the program and always gives the same value.
 */
fun FirPropertySymbol.isIntrinsicArraySize(session: FirSession): Boolean =
    callableId?.isPrimitiveArraySize() == true && !hasUserModel(session)

/**
 * Whether [this] call reads or writes an element of a modelled primitive array without a user's external model. Such calls are intrinsic: they move
 * nothing.
 */
fun FirFunctionCall.isPrimitiveArrayElementAccess(session: FirSession): Boolean {
    val symbol = toResolvedCallableSymbol() ?: return false
    val id = symbol.callableId ?: return false
    return id.classId in primitiveArrayClassIds && (id.callableName == getName || id.callableName == setName) &&
            !symbol.hasUserModel(session)
}

/**
 * A stdlib function that loops over the elements of its receiver, calling its last argument on each. It is called
 * [name] or one of [aliases], which the library documents as the same operation.
 */
enum class ElementLoop(name: String, val arity: Int = 1, val lambdaArity: Int = 1, aliases: List<String> = emptyList()) {
    ForEach("forEach"),
    ForEachIndexed("forEachIndexed", lambdaArity = 2),
    Count("count"),
    Fold("fold", arity = 2, lambdaArity = 2),
    MapElements("map"),
    MapNotNullElements("mapNotNull"),
    FilterElements("filter"),
    FilterNotElements("filterNot"),
    AnyMatch("any"),
    AllMatch("all"),
    NoneMatch("none"),
    IndexOfFirst("indexOfFirst"),
    FirstOrNull("firstOrNull", aliases = listOf("find"));

    val callableName: Name = Name.identifier(name)

    /** Whether the loop builds a List of its results. */
    val buildsList: Boolean
        get() = this in MapElements..FilterNotElements

    val callableNames: List<Name> = listOf(callableName) + aliases.map(Name::identifier)
}

/** Whether the resolved overload iterates an Iterable or Map through the collection template. */
fun FirFunctionCall.isCollectionLoop(session: FirSession): Boolean = toResolvedCallableSymbol()?.isCollectionLoop(session) == true

fun FirCallableSymbol<*>.isCollectionLoop(session: FirSession): Boolean {
    val loop = collectionElementLoop(session) ?: return false
    if (loop.buildsList &&
        resolvedReturnType.classId != ClassId.topLevel(FqName("kotlin.collections.List"))) return false
    return when (resolvedReceiverTypeRef?.coneType?.classId) {
        ClassId.topLevel(FqName("kotlin.collections.Iterable")),
        ClassId.topLevel(FqName("kotlin.collections.List")) -> true
        ClassId.topLevel(FqName("kotlin.collections.Map")) -> loop == ElementLoop.ForEach || loop == ElementLoop.MapElements
        else -> false
    }
}

/** Whether this stdlib element loop reads a modelled primitive array receiver without moving it. */
fun FirFunctionCall.isPrimitiveArrayLoop(session: FirSession): Boolean = toResolvedCallableSymbol()?.isPrimitiveArrayLoop(session) == true

fun FirCallableSymbol<*>.isPrimitiveArrayLoop(session: FirSession): Boolean {
    val loop = collectionElementLoop(session) ?: return false
    return !loop.buildsList &&
            resolvedReceiverTypeRef?.coneType?.classId in primitiveArrayClassIds
}

/** Whether this parameter of an element loop takes the initial accumulator, which the loop can return. */
fun FirValueParameterSymbol.isLoopAccumulator(session: FirSession): Boolean {
    val function = containingDeclarationSymbol as? FirFunctionSymbol<*> ?: return false
    return (function.isCollectionLoop(session) || function.isPrimitiveArrayLoop(session)) && this != function.valueParameterSymbols.last()
}

private fun FirCallableSymbol<*>.collectionElementLoop(session: FirSession): ElementLoop? {
    val id = callableId ?: return null
    if (id.packageName != FqName("kotlin.collections") || id.className != null || hasUserModel(session)) return null
    val function = this as? FirFunctionSymbol<*> ?: return null
    return ElementLoop.entries.firstOrNull {
        id.callableName in it.callableNames && it.arity == function.valueParameterSymbols.size &&
                function.valueParameterSymbols.last().resolvedReturnType.classId ==
                ClassId.topLevel(FqName("kotlin.Function${it.lambdaArity}"))
    }
}
