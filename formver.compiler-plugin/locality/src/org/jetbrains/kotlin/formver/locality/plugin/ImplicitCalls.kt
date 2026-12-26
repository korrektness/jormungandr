/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.locality.plugin

import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.expressions.FirAnonymousObjectExpression
import org.jetbrains.kotlin.fir.analysis.checkers.unsubstitutedScope
import org.jetbrains.kotlin.fir.resolve.symbol
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.isNullableAny
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.getSealedClassInheritors
import org.jetbrains.kotlin.fir.declarations.utils.correspondingValueParameterFromPrimaryConstructor
import org.jetbrains.kotlin.fir.declarations.utils.isData
import org.jetbrains.kotlin.fir.declarations.utils.isExpect
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.declarations.utils.isInlineOrValue
import org.jetbrains.kotlin.fir.declarations.utils.isSealed
import org.jetbrains.kotlin.fir.expressions.FirCall
import org.jetbrains.kotlin.fir.expressions.FirEqualityOperatorCall
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirLiteralExpression
import org.jetbrains.kotlin.fir.expressions.FirOperation
import org.jetbrains.kotlin.fir.expressions.FirStringConcatenationCall
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.resolve.defaultType
import org.jetbrains.kotlin.fir.resolve.fullyExpandedType
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirEnumEntrySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.types.ConeDefinitelyNotNullType
import org.jetbrains.kotlin.fir.types.ConeIntersectionType
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.ConeTypeParameterType
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.fir.types.lowerBoundIfFlexible
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.types.type
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.formver.common.CalleeModel
import org.jetbrains.kotlin.formver.common.calleeModel
import org.jetbrains.kotlin.formver.common.isLibraryDeclaration
import org.jetbrains.kotlin.formver.intrinsics.plugin.stringBuilderClassIds
import org.jetbrains.kotlin.formver.readonly.plugin.isLawfulEquality
import org.jetbrains.kotlin.formver.readonly.plugin.isPure
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.StandardClassIds
import org.jetbrains.kotlin.util.OperatorNameConventions

/** The calls that a syntax node or a library function makes without a call node of their own. */
private enum class ImplicitCall {
    /** The `equals` of `==` and `!=`. */
    EQUALS,

    /** The `toString` of a string template, with the `hashCode` that an inherited `toString` runs. */
    TO_STRING,

    /** The `hashCode` with which a library function looks a value up. */
    HASH_CODE,
}

/**
 * The operands of [this] that the calls it makes implicitly may keep: those of `==`, `!=` or a string template that
 * may run code of the program, and the arguments of a library function with a bundled `@Pure` model whose `equals` or
 * `hashCode` may. Such a callee may store what it receives, as any call may with an argument for a parameter that does
 * not borrow. A `@Pure` model that the user supplies vouches for these calls too.
 */
context(context: CheckerContext)
fun FirCall.implicitlyKeptOperands(): List<FirExpression> = when (this) {
    is FirEqualityOperatorCall -> {
        val compares = (operation == FirOperation.EQ || operation == FirOperation.NOT_EQ) &&
                arguments.none { it is FirLiteralExpression && it.value == null }
        if (compares && ImplicitCall.EQUALS.mayRunProgramCode(arguments.first().resolvedType)) arguments else emptyList()
    }
    is FirStringConcatenationCall ->
        arguments.filter { it !is FirLiteralExpression && ImplicitCall.TO_STRING.mayRunProgramCode(it.resolvedType) }
    is FirFunctionCall ->
        if (hasBundledPureModel()) arguments.filter { lookupMayRunProgramCode(it.resolvedType) } else emptyList()
    else -> emptyList()
}

/**
 * The key of a [call][this] of `MutableMap.getOrPut` and the function that gives a missing value, when the search for the key,
 * which runs before that function, may keep the key; `null` for any other call.
 */
context(context: CheckerContext)
fun FirFunctionCall.keyKeptBeforeDefault(): Pair<FirExpression, FirExpression>? {
    if (!isMutableMapGetOrPut()) return null
    val arguments = resolvedArgumentMapping?.entries?.associate { (argument, parameter) -> parameter.name.asString() to argument } ?: return null
    val key = arguments.getValue("key").takeIf { lookupMayRunProgramCode(it.resolvedType) } ?: return null
    return key to arguments.getValue("defaultValue")
}

private val getOrPutId = CallableId(StandardClassIds.BASE_COLLECTIONS_PACKAGE, Name.identifier("getOrPut"))

/** Whether this is a call of the library's `MutableMap.getOrPut`. */
fun FirFunctionCall.isMutableMapGetOrPut(): Boolean {
    val symbol = toResolvedCallableSymbol() ?: return false
    return symbol.callableId == getOrPutId && symbol.isLibraryDeclaration() &&
            symbol.resolvedReceiverTypeRef?.coneType?.classId == StandardClassIds.MutableMap
}

/** Whether the `equals` or `hashCode` that a library function calls on a value of [type] to look it up may run code. */
context(context: CheckerContext)
private fun lookupMayRunProgramCode(type: ConeKotlinType): Boolean =
    ImplicitCall.EQUALS.mayRunProgramCode(type) || ImplicitCall.HASH_CODE.mayRunProgramCode(type)

context(context: CheckerContext)
private fun FirFunctionCall.hasBundledPureModel(): Boolean {
    val callee = toResolvedCallableSymbol() ?: return false
    return callee.calleeModel(context.session) == CalleeModel.BUNDLED && callee.isPure(context.session)
}

private val valueClassIds = StandardClassIds.primitiveTypes + StandardClassIds.unsignedTypes +
        StandardClassIds.String + StandardClassIds.Unit + StandardClassIds.Nothing

/** Whether the `toString` that a concatenation calls on a value of [type] may run code, as [implicitlyKeptOperands] decides. */
context(context: CheckerContext)
fun implicitToStringMayRunProgramCode(type: ConeKotlinType): Boolean = ImplicitCall.TO_STRING.mayRunProgramCode(type)

/** Whether every value of [type], or `null`, always prints as the same text. */
context(context: CheckerContext)
fun printsAsImmutableValue(type: ConeKotlinType): Boolean = type.fullyExpandedType().lowerBoundIfFlexible().classId in valueClassIds

/**
 * Whether [this] call on a value of [type] may run code of the program, or of a library that SnaKt knows nothing about.
 * A class in [visited] is one whose components are being asked about, so a recursive component counts as such code.
 */
context(context: CheckerContext)
private fun ImplicitCall.mayRunProgramCode(type: ConeKotlinType, visited: Set<FirRegularClassSymbol> = emptySet()): Boolean {
    val expanded = type.fullyExpandedType().lowerBoundIfFlexible()
    return when (expanded) {
        is ConeDefinitelyNotNullType -> mayRunProgramCode(expanded.original, visited)
        is ConeIntersectionType -> expanded.intersectedTypes.all { mayRunProgramCode(it, visited) }
        is ConeTypeParameterType -> {
            val parameter = expanded.lookupTag.symbol
            !(this != ImplicitCall.TO_STRING && parameter.isLawfulEquality(context.session)) &&
                    parameter.resolvedBounds.all { mayRunProgramCode(it.coneType, visited) }
        }
        else -> {
            if (expanded.classId in valueClassIds) return false
            if (this == ImplicitCall.TO_STRING && expanded.classId in stringBuilderClassIds) return false
            val cls = expanded.toRegularClassSymbol() ?: return true
            if (cls.isExpect || cls in visited) return true
            when (this) {
                ImplicitCall.EQUALS -> equalsMayRunProgramCode(cls, visited + cls)
                ImplicitCall.TO_STRING -> toStringMayRunProgramCode(cls, visited + cls)
                ImplicitCall.HASH_CODE -> hashCodeMayRunProgramCode(cls, visited + cls)
            }
        }
    }
}

context(context: CheckerContext)
private fun equalsMayRunProgramCode(cls: FirRegularClassSymbol, visited: Set<FirRegularClassSymbol>): Boolean {
    if (context.session.hasIdentityEquality(cls)) return false
    val implementation = context.session.equalsImplementation(cls)
    if (cls.isData && implementation.isGeneratedIn(cls)) {
        return cls.componentsMayRunProgramCode(ImplicitCall.EQUALS, visited)
    }
    return !(cls.isFinal && implementation.isPure(context.session))
}

@OptIn(DirectDeclarationsAccess::class, SymbolInternals::class)
context(context: CheckerContext)
private fun toStringMayRunProgramCode(cls: FirRegularClassSymbol, visited: Set<FirRegularClassSymbol>): Boolean {
    val session = context.session
    val implementation = session.toStringImplementation(cls)
    val declaringClass = implementation.callableId.classId
    if (cls.classKind == ClassKind.ENUM_CLASS) {
        return cls.mayHaveEntryBodies() || declaringClass != StandardClassIds.Any && declaringClass != StandardClassIds.Enum
    }
    if (cls.isSealed && cls.classKind != ClassKind.OBJECT) {
        return session.sealedInheritors(cls)
            .any { it == null || ImplicitCall.TO_STRING.mayRunProgramCode(it.defaultType(), visited) }
    }
    if (!cls.isFinal) return true
    if ((cls.isData || cls.isInlineOrValue) && implementation.isGeneratedIn(cls)) {
        return cls.componentsMayRunProgramCode(ImplicitCall.TO_STRING, visited)
    }
    if (implementation.isPure(session)) return false
    return declaringClass != StandardClassIds.Any || hashCodeMayRunProgramCode(cls, visited)
}

context(context: CheckerContext)
private fun hashCodeMayRunProgramCode(cls: FirRegularClassSymbol, visited: Set<FirRegularClassSymbol>): Boolean {
    val session = context.session
    if (cls.classKind == ClassKind.ENUM_CLASS) return false
    if (cls.isSealed && cls.classKind != ClassKind.OBJECT) {
        return session.sealedInheritors(cls)
            .any { it == null || ImplicitCall.HASH_CODE.mayRunProgramCode(it.defaultType(), visited) }
    }
    if (!cls.isFinal) return true
    val implementation = session.hashCodeImplementation(cls)
    if ((cls.isData || cls.isInlineOrValue) && implementation.isGeneratedIn(cls)) {
        return cls.componentsMayRunProgramCode(ImplicitCall.HASH_CODE, visited)
    }
    return implementation.callableId.classId != StandardClassIds.Any && !implementation.isPure(session)
}

/** Whether an entry of the enum class [this] may declare members of its own. */
@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
fun FirRegularClassSymbol.mayHaveEntryBodies(): Boolean =
    if (origin != FirDeclarationOrigin.Source) !isFinal
    else declarationSymbols.filterIsInstance<FirEnumEntrySymbol>().any { entry ->
        val entryObject = (entry.fir.initializer as? FirAnonymousObjectExpression)?.anonymousObject
        entryObject?.declarations.orEmpty().any { it !is FirConstructor }
    }

/** Whether the compiler generates this member of the data or value class [cls], in place of one that `Any` declares. */
private fun FirNamedFunctionSymbol.isGeneratedIn(cls: FirRegularClassSymbol): Boolean =
    cls.origin == FirDeclarationOrigin.Source && (callableId.classId == StandardClassIds.Any ||
            callableId.classId == cls.classId && origin != FirDeclarationOrigin.Source)

/**
 * Whether [call] on a component of the data or value class [this], as its generated member makes it, may run code. The
 * generated `toString` prints the elements of an array component, and the generated `hashCode` hashes them.
 */
@OptIn(DirectDeclarationsAccess::class)
context(context: CheckerContext)
private fun FirRegularClassSymbol.componentsMayRunProgramCode(
    call: ImplicitCall, visited: Set<FirRegularClassSymbol>,
): Boolean {
    val components = declarationSymbols.filterIsInstance<FirPropertySymbol>()
        .filter { it.correspondingValueParameterFromPrimaryConstructor != null }
    return components.any {
        val type = it.resolvedReturnType
        if (call != ImplicitCall.EQUALS && type.classId == StandardClassIds.Array) {
            val element = type.typeArguments.single().type
            element == null || call.mayRunProgramCode(element, visited)
        } else call.mayRunProgramCode(type, visited)
    }
}

/** The `equals` that instances of exactly [cls] run. */
context(context: CheckerContext)
fun FirSession.equalsImplementation(cls: FirRegularClassSymbol): FirNamedFunctionSymbol =
    memberImplementation(cls, OperatorNameConventions.EQUALS) {
        it.valueParameterSymbols.size == 1 && it.valueParameterSymbols.single().resolvedReturnType.isNullableAny
    }

/** The `hashCode` that instances of exactly [cls] run. */
context(context: CheckerContext)
fun FirSession.hashCodeImplementation(cls: FirRegularClassSymbol): FirNamedFunctionSymbol =
    memberImplementation(cls, OperatorNameConventions.HASH_CODE) { it.valueParameterSymbols.isEmpty() }

context(context: CheckerContext)
private fun FirSession.toStringImplementation(cls: FirRegularClassSymbol): FirNamedFunctionSymbol =
    memberImplementation(cls, OperatorNameConventions.TO_STRING) { it.valueParameterSymbols.isEmpty() }

/**
 * The member of `Any` with [name] that instances of exactly [cls] run. The scope of a class may name `Any`'s declaration for
 * a member that both a superclass and an interface supply, so the superclasses decide whether it is overridden.
 */
context(context: CheckerContext)
private fun FirSession.memberImplementation(
    cls: FirRegularClassSymbol, name: Name, matches: (FirNamedFunctionSymbol) -> Boolean,
): FirNamedFunctionSymbol {
    val candidates = mutableListOf<FirNamedFunctionSymbol>()
    cls.unsubstitutedScope().processFunctionsByName(name) { if (it.receiverParameterSymbol == null && matches(it)) candidates += it }
    val member = candidates.single().unwrapFakeOverrides()
    if (member.callableId.classId != StandardClassIds.Any) return member
    val superclass = cls.resolvedSuperTypes.mapNotNull { it.toRegularClassSymbol(this) }.firstOrNull { it.classKind == ClassKind.CLASS }
    return superclass?.let { memberImplementation(it, name, matches) } ?: member
}

/** Whether every value of [cls], including values of its subclasses, has `Any.equals` or `Enum.equals`. */
context(context: CheckerContext)
fun FirSession.hasIdentityEquality(
    cls: FirRegularClassSymbol, visited: MutableSet<FirRegularClassSymbol> = mutableSetOf(),
): Boolean {
    if (!visited.add(cls)) return true
    if (cls.isInlineOrValue || cls.isData || cls.isExpect) return false
    val declaringClass = equalsImplementation(cls).callableId.classId
    if (declaringClass != StandardClassIds.Any && declaringClass != StandardClassIds.Enum) return false
    return when {
        cls.classKind == ClassKind.ENUM_CLASS || cls.classKind == ClassKind.OBJECT -> true
        cls.isSealed -> sealedInheritors(cls).all { it != null && hasIdentityEquality(it, visited) }
        else -> cls.isFinal && cls.classKind == ClassKind.CLASS
    }
}

/** The direct subclasses of the sealed class [cls], with `null` for one that cannot be found. */
@OptIn(SymbolInternals::class)
fun FirSession.sealedInheritors(cls: FirRegularClassSymbol): List<FirRegularClassSymbol?> =
    cls.fir.getSealedClassInheritors(this)
        .map { symbolProvider.getClassLikeSymbolByClassId(it) as? FirRegularClassSymbol }
