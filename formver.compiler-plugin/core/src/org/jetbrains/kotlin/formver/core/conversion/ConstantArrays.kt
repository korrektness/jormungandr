/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.locality.plugin.InitializationKind
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.descriptors.Visibilities
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.caches.createCache
import org.jetbrains.kotlin.fir.caches.firCachesFactory
import org.jetbrains.kotlin.fir.caches.getValue
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirAnonymousFunction
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirEnumEntry
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.utils.isConst
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.declarations.utils.isStatic
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.fir.expressions.impl.FirElseIfTrueCondition
import org.jetbrains.kotlin.fir.extensions.FirExtensionSessionComponent
import org.jetbrains.kotlin.fir.references.FirReference
import org.jetbrains.kotlin.fir.references.FirResolvedNamedReference
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.references.toResolvedPropertySymbol
import org.jetbrains.kotlin.fir.resolve.providers.firProvider
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirEnumEntrySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.types.FirTypeRef
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.fir.types.isAny
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.common.isLibraryDeclaration
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.GenericArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeInvariantEmbedding
import org.jetbrains.kotlin.formver.intrinsics.plugin.genericArrayGetId
import org.jetbrains.kotlin.formver.intrinsics.plugin.isPrimitiveArrayGet
import org.jetbrains.kotlin.formver.locality.plugin.initializationCode
import org.jetbrains.kotlin.formver.uniqueness.plugin.isCustom
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.StandardClassIds

/** An array of [size] elements that `C(size, init)` creates and that never changes afterwards. */
internal data class ConstantArray(val size: IntLit, val init: FirAnonymousFunction)

/** The [ConstantArray] that each property holds, or `null`; see "Constant arrays" in SPECIFICATIONS.md. */
class ConstantArrays(session: FirSession) : FirExtensionSessionComponent(session) {
    private val arrays = session.firCachesFactory.createCache { property: FirPropertySymbol -> property.constantArray(session) }

    internal fun of(property: FirPropertySymbol): ConstantArray? = arrays.getValue(property)
}

private val FirSession.constantArrays: ConstantArrays by FirSession.sessionComponentAccessor()

/**
 * The array [this] holds, when it is a private `val` of a source `object` that every read finds initialized and that the
 * program uses only to read elements and the size (SPECIFICATIONS.md, "Constant arrays").
 */
private fun FirPropertySymbol.constantArray(session: FirSession): ConstantArray? {
    if (origin != FirDeclarationOrigin.Source || !isPrivateStoredVal()) return null
    val creation = (resolvedInitializer as? FirFunctionCall)?.takeIf { it.resolvedType == resolvedReturnType } ?: return null
    return creation.arrayCreation(session)?.takeIf { isInitializedBeforeReads(session) && isOnlyRead(session) }
}

@OptIn(SymbolInternals::class)
private fun FirPropertySymbol.isPrivateStoredVal(): Boolean =
    isVal && !isLocal && resolvedStatus.visibility == Visibilities.Private && !isCustom && fir.delegate == null

/** The array that [this] call `C(size, init)` creates, for a modelled array class `C`, a constant size and a lambda. */
private fun FirFunctionCall.arrayCreation(session: FirSession): ConstantArray? {
    val arrayClass = (calleeReference.symbol as? FirConstructorSymbol)?.callableId?.classId
    if (arrayClass != GenericArrayEmbedding.classId && PrimitiveArrayEmbedding.of(arrayClass) == null) return null
    val arguments = resolvedArgumentMapping.orEmpty().entries.associate { (argument, parameter) ->
        parameter.name.asString() to argument.unwrapArgument()
    }
    val size = (arguments["size"]?.constantEmbedding(session) as? IntLit)?.takeIf { it.value >= 0 } ?: return null
    val init = (arguments["init"] as? FirAnonymousFunctionExpression)?.anonymousFunction ?: return null
    return ConstantArray(size, init)
}

/** The size of the array that [property] holds, as a fact about [result], when it is a constant array. */
internal fun ProgramConversionContext.constantArraySizeFact(property: FirPropertySymbol, result: ExpEmbedding): ExpEmbedding? {
    val size = session.constantArrays.of(property)?.size ?: return null
    val isGeneric = property.resolvedReturnType.classId == GenericArrayEmbedding.classId
    return EqCmp(if (isGeneric) GenericArraySize(result) else PrimitiveArraySize(result), size)
}

/**
 * The element that [read] reads from [receiver] at [index]. In executable code, if [receiver] is a constant array whose
 * elements depend on nothing but their index, the element is known to be the one that the array was created with. The
 * object that holds the array must be named or `this`, so that evaluating [index] before [receiver] keeps Kotlin's order.
 */
internal fun StmtConversionContext.withConstantElement(
    receiver: FirExpression, index: ExpEmbedding, read: (ExpEmbedding) -> ExpEmbedding,
): ExpEmbedding {
    if (!allowsOpaqueExpression) return read(index)
    val access = (receiver as? FirPropertyAccessExpression)?.takeIf { it.dispatchReceiver.namesObject() }
    val array = access?.calleeReference?.toResolvedPropertySymbol()?.let(session.constantArrays::of)
    val init = array?.init?.takeIf { it.dependsOnlyOnParameters() } ?: return read(index)
    val position = declareAnonVar(IntLit(0).type, index)
    val element = pureLambdaValue(init, mapOf(init.valueParameters.single().symbol to position.variable)) ?: return read(index)
    return blockOf(position, read(position.variable).withInvariants {
        invariants.add(TypeInvariantEmbedding { EqCmp(it, element) })
    })
}

/** Whether every use of [this] private property reads an element or the size of the array it holds. */
@OptIn(SymbolInternals::class)
private fun FirPropertySymbol.isOnlyRead(session: FirSession): Boolean {
    val property = this
    var onlyRead = true
    fun FirExpression?.isArray() = this is FirPropertyAccessExpression && calleeReference.symbol == property
    val visitor = object : FirVisitorVoid() {
        override fun visitElement(element: FirElement) {
            if (element is FirResolvedNamedReference && element.resolvedSymbol == property) onlyRead = false
            val array = (element as? FirQualifiedAccessExpression)?.dispatchReceiver
            if (!array.isArray() || !element.readsArray()) return element.acceptChildren(this)
            (array as FirPropertyAccessExpression).dispatchReceiver?.accept(this)
            (element as? FirFunctionCall)?.argumentList?.accept(this)
        }
    }
    val file = session.firProvider.getFirCallableContainerFile(property) ?: return false
    file.accept(visitor)
    return onlyRead
}

private fun FirElement.readsArray(): Boolean {
    val callee = (this as? FirQualifiedAccessExpression)?.toResolvedCallableSymbol()?.callableId ?: return false
    return callee.isPrimitiveArrayGet() || callee == genericArrayGetId ||
            this is FirPropertyAccessExpression && callee.callableName.asString() == "size"
}

/**
 * Whether no code of the program can read [this] property of an `object` before its initializer has run. The first use
 * of the object, or of the class it is the companion of, runs the initializers of that class and its superclasses. Up to
 * the property's own, they must call no code of the program and not read the property.
 */
@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
private fun FirPropertySymbol.isInitializedBeforeReads(session: FirSession): Boolean {
    val owner = dispatchReceiverType?.toRegularClassSymbol(session) ?: return false
    if (owner.classKind != ClassKind.OBJECT || owner.resolvedSuperTypes.any { !it.isAny }) return false
    val outer = if (!owner.resolvedStatus.isCompanion) null
        else owner.classId.outerClassId?.let(session.symbolProvider::getClassLikeSymbolByClassId) as? FirRegularClassSymbol ?: return false
    val enumClass = outer?.classId?.takeIf { outer.classKind == ClassKind.ENUM_CLASS }
    val initialization = QuietInitialization(this, owner, enumClass, session)
    if (outer != null && enumClass != null) {
        if (outer.resolvedSuperTypes.any { it.classId != StandardClassIds.Enum }) return false
        if (!outer.fir.declarations.all(initialization::createsEntriesQuietly)) return false
    } else if (outer != null && outer.resolvedSuperTypes.any { !it.isAny }) return false
    val declarations = owner.fir.declarations
    return declarations.subList(0, declarations.indexOf(fir) + 1).all(initialization::isQuiet)
}

/**
 * Recognizes the code that is allowed to run before [property] of [owner] is stored: code that cannot run code of the
 * program. [enumClass] is the enum class that [owner] is the companion of, if it is one. Everything not listed is rejected.
 */
private class QuietInitialization(
    private val property: FirPropertySymbol,
    private val owner: FirRegularClassSymbol,
    private val enumClass: ClassId?,
    private val session: FirSession,
) {
    fun isQuiet(declaration: FirDeclaration): Boolean = declaration.initializationCode.all { piece ->
        when (piece.kind) {
            InitializationKind.PROPERTY_INITIALIZER -> (declaration as FirProperty).isConst || isQuiet(piece.code)
            InitializationKind.INTERFACE_DELEGATE, InitializationKind.UNKNOWN -> isQuiet(piece.code)
            InitializationKind.PROPERTY_DELEGATE, InitializationKind.INIT_BLOCK -> false
            InitializationKind.CONSTRUCTOR_DELEGATION, InitializationKind.CONSTRUCTOR_BODY, InitializationKind.DEFAULT_VALUE,
            InitializationKind.ENUM_ENTRY -> true
        }
    }

    /** Whether [declaration] of an enum class lets the class create its entries quietly. */
    @OptIn(DirectDeclarationsAccess::class)
    fun createsEntriesQuietly(declaration: FirDeclaration): Boolean = when (declaration) {
        is FirEnumEntry -> declaration.initializer.let { entry ->
            entry == null || entry is FirAnonymousObjectExpression && entry.anonymousObject.declarations.all { member ->
                member is FirConstructor && member.delegatedConstructor?.argumentList?.arguments.orEmpty().all(::isQuiet)
            }
        }
        is FirConstructor -> declaration.isPrimary && declaration.valueParameters.all { it.defaultValue?.let(::isQuiet) != false }
        else -> isQuiet(declaration)
    }

    private fun isQuiet(code: FirElement): Boolean = when (code) {
        is FirTypeRef, is FirReference, is FirLiteralExpression -> true
        is FirPropertyAccessExpression -> readsQuietly(code)
        is FirFunctionCall -> when {
            code.isPrimitiveArithmetic() -> isQuiet(code.dispatchReceiver!!) && code.arguments.all(::isQuiet)
            code.isArrayCreation() -> code.arguments.all { runsQuietly(it.unwrapArgument()) }
            code.readsArray() -> isEarlierArray(code.dispatchReceiver) && code.arguments.all(::isQuiet)
            code.toResolvedCallableSymbol()?.callableId == findId ->
                isEntries(code.extensionReceiver) && code.arguments.all { runsQuietly(it.unwrapArgument()) }
            else -> false
        }
        is FirEqualityOperatorCall -> code.arguments.all { it.resolvedType.classId in StandardClassIds.primitiveTypes && isQuiet(it) }
        is FirBlock, is FirReturnExpression, is FirElvisExpression, is FirComparisonExpression, is FirBooleanOperatorExpression,
        is FirWhenExpression, is FirWhenBranch, is FirElseIfTrueCondition -> childrenAreQuiet(code)
        else -> false
    }

    private fun childrenAreQuiet(code: FirElement): Boolean {
        var quiet = true
        code.acceptChildren(object : FirVisitorVoid() {
            override fun visitElement(element: FirElement) {
                quiet = quiet && isQuiet(element)
            }
        })
        return quiet
    }

    /** Whether evaluating [argument] is quiet, and so is calling it if it is a lambda. */
    private fun runsQuietly(argument: FirExpression): Boolean =
        if (argument is FirAnonymousFunctionExpression) argument.anonymousFunction.body?.let(::isQuiet) != false else isQuiet(argument)

    @OptIn(SymbolInternals::class)
    private fun readsQuietly(access: FirPropertyAccessExpression): Boolean = when (val symbol = access.calleeReference.symbol) {
        is FirValueParameterSymbol -> true
        is FirEnumEntrySymbol -> symbol.callableId.classId == enumClass
        is FirPropertySymbol -> when {
            symbol.resolvedStatus.isConst -> access.explicitReceiver.let { it == null || it.namesObject() }
            access.readsArray() -> isEarlierArray(access.dispatchReceiver)
            else -> enumClass != null && symbol.callableId?.classId == enumClass && symbol.isFinal && !symbol.isCustom &&
                    symbol.fir.delegate == null && access.dispatchReceiver?.let(::isQuiet) == true
        }
        else -> false
    }

    /** Whether [expression] reads a constant array that [owner] stores before [property]. */
    @OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
    private fun isEarlierArray(expression: FirExpression?): Boolean {
        val access = (expression as? FirPropertyAccessExpression)?.takeIf { it.dispatchReceiver.namesObject() } ?: return false
        val symbol = access.calleeReference.symbol as? FirPropertySymbol ?: return false
        val declarations = owner.fir.declarations
        return symbol.fir in declarations.subList(0, declarations.indexOf(property.fir)) && session.constantArrays.of(symbol) != null
    }

    /** Whether [expression] reads the generated `entries` of [enumClass]. */
    private fun isEntries(expression: FirExpression?): Boolean {
        val symbol = (expression as? FirPropertyAccessExpression)?.calleeReference?.symbol as? FirPropertySymbol ?: return false
        return enumClass != null && symbol.isStatic && symbol.callableId?.classId == enumClass && symbol.name.asString() == "entries"
    }
}

/** Whether [this] receiver is `this` or the name of an object or class, whose evaluation calls no function. */
private fun FirExpression?.namesObject(): Boolean = this is FirThisReceiverExpression || this is FirResolvedQualifier

/** `Iterable<T>.find`, which iterates over the receiver and passes each element to its lambda alone. */
private val findId = CallableId(FqName("kotlin.collections"), Name.identifier("find"))

private fun FirFunctionCall.isArrayCreation(): Boolean =
    (calleeReference.symbol as? FirConstructorSymbol)?.callableId?.classId.let {
        it == GenericArrayEmbedding.classId || PrimitiveArrayEmbedding.of(it) != null
    }

/** Whether [this] call is a member of a primitive type with a primitive result, such as an operator or a conversion. */
private fun FirFunctionCall.isPrimitiveArithmetic(): Boolean =
    dispatchReceiver?.resolvedType?.classId in StandardClassIds.primitiveTypes && resolvedType.classId in StandardClassIds.primitiveTypes &&
            toResolvedCallableSymbol()?.isLibraryDeclaration() == true

/** Whether the body of [this] function computes a value from its parameters and constants with operators of primitive types alone. */
private fun FirAnonymousFunction.dependsOnlyOnParameters(): Boolean {
    var closed = true
    body?.accept(object : FirVisitorVoid() {
        override fun visitElement(element: FirElement) {
            when (element) {
                is FirPropertyAccessExpression ->
                    closed = closed && (element.calleeReference.symbol in valueParameters.map { it.symbol } ||
                            element.calleeReference.toResolvedPropertySymbol()?.resolvedStatus?.isConst == true)
                is FirFunctionCall -> {
                    closed = closed && element.isPrimitiveArithmetic()
                    element.acceptChildren(this)
                }
                is FirTypeRef, is FirReference, is FirLiteralExpression -> {}
                is FirBlock, is FirReturnExpression, is FirArgumentList, is FirComparisonExpression, is FirEqualityOperatorCall,
                is FirBooleanOperatorExpression, is FirWhenExpression, is FirWhenBranch,
                is FirElseIfTrueCondition -> element.acceptChildren(this)
                else -> closed = false
            }
        }
    })
    return closed
}
