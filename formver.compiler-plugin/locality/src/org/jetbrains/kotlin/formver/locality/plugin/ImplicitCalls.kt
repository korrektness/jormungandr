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
import org.jetbrains.kotlin.fir.expressions.FirLiteralExpression
import org.jetbrains.kotlin.fir.expressions.FirOperation
import org.jetbrains.kotlin.fir.expressions.FirStringConcatenationCall
import org.jetbrains.kotlin.fir.expressions.arguments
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
import org.jetbrains.kotlin.formver.intrinsics.plugin.stringBuilderClassIds
import org.jetbrains.kotlin.formver.readonly.plugin.isLawfulEquality
import org.jetbrains.kotlin.formver.readonly.plugin.isPure
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.StandardClassIds
import org.jetbrains.kotlin.util.OperatorNameConventions

/** The calls that a syntax node makes without a call node of its own. */
private enum class ImplicitCall {
    /** The `equals` of `==` and `!=`. */
    EQUALS,

    /** The `toString` of a string template, with the `hashCode` that an inherited `toString` runs. */
    TO_STRING,
}

/**
 * The operands of [this] that the calls it makes implicitly may keep: those of `==`, `!=` or a string template that
 * may run code of the program. Such a callee may store what it receives, as any call may with an argument for a
 * parameter that does not borrow.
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
    else -> emptyList()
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
            !(this == ImplicitCall.EQUALS && parameter.isLawfulEquality(context.session)) &&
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
    if (declaringClass != StandardClassIds.Any) return true
    val hashCode = session.hashCodeImplementation(cls)
    return hashCode.callableId.classId != StandardClassIds.Any && !hashCode.isPure(session)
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
 * generated `toString` prints the elements of an array component.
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
        if (call == ImplicitCall.TO_STRING && type.classId == StandardClassIds.Array) {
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
