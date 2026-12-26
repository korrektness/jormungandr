/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.impl.FirDefaultPropertyGetter
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirSmartCastExpression
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.scopes.impl.typeAliasConstructorInfo
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.types.ConeClassLikeType
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.isMarkedOrFlexiblyNullable
import org.jetbrains.kotlin.fir.types.lowerBoundIfFlexible
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.types.type
import org.jetbrains.kotlin.formver.common.hasUserModel
import org.jetbrains.kotlin.formver.common.isLibraryDeclaration
import org.jetbrains.kotlin.formver.core.embeddings.callables.CallableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.callables.insertCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.intrinsics.plugin.stringBuilderClassIds
import org.jetbrains.kotlin.formver.locality.plugin.receiverTemporaryInitializer
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.StandardClassIds
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.formver.uniqueness.plugin.plainSuperclasses
import org.jetbrains.kotlin.formver.uniqueness.plugin.isThrowableClass

private val valueClassIds: Set<ClassId> = setOf(
    StandardClassIds.String, StandardClassIds.Char, StandardClassIds.Boolean,
    StandardClassIds.Byte, StandardClassIds.Short, StandardClassIds.Int, StandardClassIds.Long,
    StandardClassIds.Float, StandardClassIds.Double,
    StandardClassIds.UByte, StandardClassIds.UShort, StandardClassIds.UInt, StandardClassIds.ULong,
)

private val recordClassIds: Set<ClassId> = setOf(ClassId.topLevel(FqName("kotlin.Pair")), ClassId.topLevel(FqName("kotlin.Triple")))

private val kotlinPackage = FqName("kotlin")
private val collectionsPackage = FqName("kotlin.collections")
private val TO = Name.identifier("to")
private val TO_STRING = Name.identifier("toString")
private val HASH_CODE = Name.identifier("hashCode")
private val EQUALS = Name.identifier("equals")
private val ADD = Name.identifier("add")

private fun collectionFunctions(vararg names: String): Set<Name> = names.map(Name::identifier).toSet()

/** Collection factories that allocate and copy their arguments, calling no method of an element. */
private val listFactories = collectionFunctions(
    "emptyList", "listOf", "listOfNotNull", "mutableListOf", "arrayListOf", "emptySet", "emptyMap",
)

/**
 * Hashed collection factories: an overload without a `vararg` parameter, such as `setOf(element)`, allocates only; a
 * `vararg` overload calls `hashCode` and `equals` of the elements or keys.
 */
private val hashedFactories = collectionFunctions(
    "setOf", "mutableSetOf", "hashSetOf", "linkedSetOf", "mapOf", "mutableMapOf", "hashMapOf", "linkedMapOf",
)

/** Calls that return a new list of a class whose `add(element)` appends without throwing. */
private val growableListFactories = setOf(
    CallableId(collectionsPackage, Name.identifier("mutableListOf")),
    CallableId(collectionsPackage, Name.identifier("arrayListOf")),
)
private val arrayListClassId = ClassId.topLevel(FqName("java.util.ArrayList"))
private val mutableListClassId = ClassId.topLevel(FqName("kotlin.collections.MutableList"))
private val listGetId = CallableId(StandardClassIds.List, Name.identifier("get"))

/**
 * Whether [this] call is to a library function that throws no exception here other than by resource exhaustion
 * (SPECIFICATIONS.md, "Exception freedom"): `to`, the constructor of `Pair` or `Triple`, `toString`, `hashCode` or
 * `equals` on a receiver of a [valueClassIds] type, a `StringBuilder` constructor without a capacity, the `ArrayList` constructor without arguments, a collection factory that calls no element method, and
 * `add(element)` on a list that [isGrowableList]. None of these calls can dispatch to source code. A callee with a
 * user's external model throws as that model says.
 */
fun FirFunctionCall.isExceptionFreeLibraryCall(session: FirSession): Boolean {
    val symbol = (toResolvedCallableSymbol()?.unaliased() as? FirFunctionSymbol<*>)
        ?.takeIf { it.isLibraryDeclaration() && !it.hasUserModel(session) } ?: return false
    val id = symbol.callableId ?: return false
    val topLevelKotlin = id.className == null && id.packageName == kotlinPackage
    return when {
        symbol is FirConstructorSymbol -> id.classId in recordClassIds || isPlainStringBuilderConstruction(id.classId) ||
                id.classId == arrayListClassId && arguments.isEmpty()
        topLevelKotlin && id.callableName == TO -> true
        id.className == null && id.packageName == collectionsPackage -> when (id.callableName) {
            in listFactories -> true
            in hashedFactories -> symbol.valueParameterSymbols.none { it.isVararg } ||
                    resolvedType.typeArguments.firstOrNull()?.type?.classId() in valueClassIds
            else -> false
        }
        id.callableName == ADD && (id.classId == mutableListClassId || id.classId == arrayListClassId) ->
            arguments.size == 1 && dispatchReceiver?.isGrowableList(session) == true
        else -> isValueTypeMethodCall(id.callableName, if (topLevelKotlin) extensionReceiver else dispatchReceiver)
    }
}

/**
 * Whether the superclass constructor [this] throws no exception other than by resource exhaustion while it runs no code of the
 * program: it belongs to a `Throwable`, to `Any`, `Enum` or an abstract collection class of the standard library, or creates an empty
 * `ArrayList`.
 */
internal fun FirConstructorSymbol.isExceptionFreeSuperclassConstructor(session: FirSession): Boolean {
    val owner = resolvedReturnType.toRegularClassSymbol(session) ?: return false
    return owner.classId in plainSuperclasses || owner.isThrowableClass(session) ||
        owner.classId == arrayListClassId && valueParameterSymbols.isEmpty()
}

private fun FirFunctionCall.isValueTypeMethodCall(name: Name, receiver: FirExpression?): Boolean {
    val arity = when (name) {
        TO_STRING, HASH_CODE -> 0
        EQUALS -> 1
        else -> return false
    }
    return arguments.size == arity && receiver?.resolvedType?.classId() in valueClassIds
}

private fun ConeKotlinType.classId(): ClassId? = (lowerBoundIfFlexible() as? ConeClassLikeType)?.lookupTag?.classId

/** A `StringBuilder()` or `StringBuilder(String)`; a capacity may be negative, and a `CharSequence` may throw. */
private fun FirFunctionCall.isPlainStringBuilderConstruction(classId: ClassId?): Boolean {
    if (classId !in stringBuilderClassIds) return false
    val argument = arguments.singleOrNull() ?: return arguments.isEmpty()
    val type = argument.resolvedType
    return !type.isMarkedOrFlexiblyNullable && type.classId() == StandardClassIds.String
}

/**
 * Whether [this] receiver is a list whose class SnaKt knows to grow on `add`: a call of `mutableListOf`,
 * `arrayListOf` or the `ArrayList` constructor, or a `val` without a custom getter that cannot be overridden and is
 * initialized by such a call.
 */
internal fun FirExpression.isGrowableList(session: FirSession): Boolean = knownCreation()?.isGrowableListAllocation(session) == true

/**
 * The call that gave the value of [this]: [this] itself, or the initializer of the `val` it reads when that has no custom
 * getter and cannot be overridden. `null` when the value may come from elsewhere.
 */
@OptIn(SymbolInternals::class)
internal fun FirExpression.knownCreation(): FirFunctionCall? {
    val expression = (this as? FirSmartCastExpression)?.originalExpression ?: this
    if (expression is FirFunctionCall) return expression
    val property = (expression as? FirPropertyAccessExpression)?.toResolvedCallableSymbol() as? FirPropertySymbol ?: return null
    property.receiverTemporaryInitializer?.let { return it.knownCreation() }
    val defaultGetter = property.getterSymbol?.fir.let { it == null || it is FirDefaultPropertyGetter }
    if (!property.isVal || property.hasDelegate) return null
    if (!property.isLocal && !(property.isFinal && defaultGetter)) return null
    return property.resolvedInitializer as? FirFunctionCall
}

internal fun FirFunctionCall.isGrowableListAllocation(session: FirSession): Boolean {
    val symbol = toResolvedCallableSymbol()?.unaliased()?.takeIf { it.isLibraryDeclaration() && !it.hasUserModel(session) } ?: return false
    return if (symbol is FirConstructorSymbol) symbol.callableId.classId == arrayListClassId
    else symbol.callableId in growableListFactories
}

private val arrayFactories = setOf("arrayOf", "arrayOfNulls", "emptyArray").map { CallableId(kotlinPackage, Name.identifier(it)) }.toSet()

/** Whether [this] is a library call that creates an `Array<T>` whose component type is that of `T`. */
internal fun FirFunctionCall.isArrayAllocation(session: FirSession): Boolean {
    val symbol = toResolvedCallableSymbol()?.unaliased()?.takeIf { it.isLibraryDeclaration() && !it.hasUserModel(session) } ?: return false
    return if (symbol is FirConstructorSymbol) symbol.callableId.classId == StandardClassIds.Array
    else symbol.callableId in arrayFactories
}

/** [this] callable, or the constructor that a typealias constructor such as `StringBuilder()` stands for. */
private fun FirCallableSymbol<*>.unaliased(): FirCallableSymbol<*> =
    (this as? FirConstructorSymbol)?.typeAliasConstructorInfo?.originalConstructor?.symbol ?: this

/** Inserts [callee] at [call] on the evaluated [args], with no exceptional exit when the call is exception-free. */
fun StmtConversionContext.insertCallAt(
    call: FirFunctionCall,
    callee: CallableEmbedding,
    args: List<ExpEmbedding>,
    returnType: TypeEmbedding,
    operands: List<FirExpression?> = call.writtenOperands(),
): ExpEmbedding = withCallSite(call, operands) {
    val collectionElement = call.toResolvedCallableSymbol()?.callableId == listGetId
    if (call.isExceptionFreeLibraryCall(session)) withoutExceptionalExits { callee.insertCall(args, this, returnType, collectionElement) }
    else callee.insertCall(args, this, returnType, collectionElement)
}
