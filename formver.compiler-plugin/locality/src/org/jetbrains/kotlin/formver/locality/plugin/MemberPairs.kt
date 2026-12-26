/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.locality.plugin

import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.directOverriddenSymbolsSafe
import org.jetbrains.kotlin.fir.analysis.checkers.unsubstitutedScope
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.fullyExpandedClass
import org.jetbrains.kotlin.fir.declarations.getSingleMatchedExpectForActualOrNull
import org.jetbrains.kotlin.fir.declarations.utils.isAbstract
import org.jetbrains.kotlin.fir.declarations.utils.isActual
import org.jetbrains.kotlin.fir.declarations.utils.isExpect
import org.jetbrains.kotlin.fir.delegatedWrapperData
import org.jetbrains.kotlin.fir.isIntersectionOverride
import org.jetbrains.kotlin.fir.resolve.fullyExpandedType
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.scopes.ScopeFunctionRequiresPrewarm
import org.jetbrains.kotlin.fir.scopes.getDirectOverriddenFunctions
import org.jetbrains.kotlin.fir.scopes.getDirectOverriddenProperties
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassLikeSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.Name

/** The code that runs when a member is called on an object of a class. [symbol] is the declaration that has it. */
sealed interface Implementation {
    val symbol: FirCallableSymbol<*>

    /** A declaration of the class itself, with or without a body, or a top-level `actual` declaration. */
    data class Written(override val symbol: FirCallableSymbol<*>) : Implementation

    /** A body that a superclass or interface of this compilation declares. */
    data class Inherited(override val symbol: FirCallableSymbol<*>) : Implementation

    /** A member generated for a `by` clause, which calls [delegateMember] on the delegate. */
    data class Forwarded(override val symbol: FirCallableSymbol<*>, val delegateMember: FirCallableSymbol<*>) : Implementation

    /** A member that the compiler generates for a data or value class. */
    data class Generated(override val symbol: FirCallableSymbol<*>) : Implementation

    /** Library, Java or separately compiled code. */
    data class Compiled(override val symbol: FirCallableSymbol<*>) : Implementation

    /** No code: an abstract member that the class does not declare. */
    data class Abstract(override val symbol: FirCallableSymbol<*>) : Implementation

    /** Code that SnaKt cannot attribute: [origin] is not classified, or no single member matches an `expect` member. */
    data class Unknown(override val symbol: FirCallableSymbol<*>, val origin: FirDeclarationOrigin) : Implementation

    /** The declaration whose annotations and contract describe what the code does. */
    val described: FirCallableSymbol<*>
        get() = (this as? Forwarded)?.delegateMember ?: symbol

    /** Whether SnaKt reads the code or its description from the sources of this compilation. */
    val isInSources: Boolean
        get() = described.unwrapFakeOverrides().origin == FirDeclarationOrigin.Source
}

/**
 * A member that objects of [owner] run, with one declaration that a caller can name for it. [owner] is null for a
 * top-level `actual` declaration. [promise] is the declaration of [member] itself, a declaration that it overrides, directly
 * ([isDirect]) or through other overrides, or its `expect` declaration ([isExpect]).
 */
data class MemberPair(
    val owner: FirClassSymbol<*>?,
    val member: FirCallableSymbol<*>,
    val implementation: Implementation,
    val promise: FirCallableSymbol<*>,
    /** [promise] with the types that the supertype of [owner] gives it. */
    val promiseInSupertype: FirCallableSymbol<*>,
    val isDirect: Boolean,
    val isExpect: Boolean,
    /** Whether the declaration that describes [implementation] is outside [owner] and overrides [promise] there, or is [promise]. */
    val isOverriddenWhereDeclared: Boolean,
) {
    /**
     * Whether [owner] itself gives [member] its promises: it declares, generates or forwards the member, combines it from
     * several supertypes, or supplies it for an `expect` member. Otherwise it inherits the member whole from one superclass.
     */
    val isIntroducedByOwner: Boolean
        get() = isExpect || member.getContainingClassSymbol() == owner

    /** Whether [implementation] and [promise] are both outside the sources, so that no check of this compilation relates them. */
    val isLibraryCode: Boolean
        get() = !implementation.isInSources && promise.origin != FirDeclarationOrigin.Source
}

/**
 * The declarations that this declaration overrides directly. A declaration outside the sources does not record that it
 * overrides, so the scope of its class answers for it.
 */
context(context: CheckerContext)
@OptIn(ScopeFunctionRequiresPrewarm::class)
private fun FirCallableSymbol<*>.directlyOverridden(): List<FirCallableSymbol<*>> {
    val declared = unwrapFakeOverrides()
    if (declared.origin == FirDeclarationOrigin.Source) return directOverriddenSymbolsSafe()
    val scope = (declared.getContainingClassSymbol() as? FirClassSymbol<*>)?.unsubstitutedScope() ?: return emptyList()
    val overridden = mutableListOf<FirCallableSymbol<*>>()
    scope.processFunctionsByName(declared.name) { if (it == declared) overridden += scope.getDirectOverriddenFunctions(it) }
    scope.processPropertiesByName(declared.name) {
        if (it == declared && it is FirPropertySymbol) overridden += scope.getDirectOverriddenProperties(it)
    }
    return overridden
}

/** This declaration and every declaration that it overrides, directly or through other overrides. */
context(context: CheckerContext)
fun FirCallableSymbol<*>.overrideFamily(): Set<FirCallableSymbol<*>> {
    val declarations = linkedSetOf<FirCallableSymbol<*>>()
    fun collect(symbol: FirCallableSymbol<*>) {
        if (declarations.add(symbol)) symbol.directlyOverridden().forEach(::collect)
    }
    collect(this)
    return declarations
}

/** The declarations of this family as they are written, each with the first member of the family that stands for it. */
private fun Set<FirCallableSymbol<*>>.written(): Map<FirCallableSymbol<*>, FirCallableSymbol<*>> {
    val written = linkedMapOf<FirCallableSymbol<*>, FirCallableSymbol<*>>()
    for (declaration in this) if (!declaration.isIntersectionOverride) written.putIfAbsent(declaration.unwrapFakeOverrides(), declaration)
    return written
}

@OptIn(SymbolInternals::class)
private val FirCallableSymbol<*>.delegateMember: FirCallableSymbol<*>?
    get() = fir.delegatedWrapperData?.wrapped?.symbol

/**
 * The implementation among [declarations], the written members of one override family, that is not declared in the
 * class of the family's member: the concrete one among those that no other one overrides. An abstract declaration that
 * overrides a concrete one leaves the member without code.
 */
context(context: CheckerContext)
private fun implementationAmong(declarations: Collection<FirCallableSymbol<*>>, member: FirCallableSymbol<*>): Implementation {
    val symbol = declarations.filter { candidate -> declarations.none { it != candidate && candidate in it.overrideFamily().written().keys } }
        .firstOrNull { it.delegateMember != null || !it.isAbstract }
        ?: return Implementation.Abstract(member.unwrapFakeOverrides())
    symbol.delegateMember?.let { return Implementation.Forwarded(symbol, it) }
    return when (val origin = symbol.origin) {
        FirDeclarationOrigin.Source -> Implementation.Inherited(symbol)
        FirDeclarationOrigin.Library, FirDeclarationOrigin.Precompiled, FirDeclarationOrigin.BuiltIns,
        FirDeclarationOrigin.BuiltInsFallback, FirDeclarationOrigin.Enhancement, FirDeclarationOrigin.RenamedForOverride,
        is FirDeclarationOrigin.Java,
        FirDeclarationOrigin.Synthetic.Builtins, FirDeclarationOrigin.Synthetic.JavaProperty,
        FirDeclarationOrigin.Synthetic.FakeHiddenInPreparationForNewJdk -> Implementation.Compiled(symbol)
        FirDeclarationOrigin.Synthetic.DataClassMember, FirDeclarationOrigin.Synthetic.FullValueClassMember,
        FirDeclarationOrigin.Synthetic.InlineClassMember -> Implementation.Generated(symbol)
        is FirDeclarationOrigin.Synthetic, is FirDeclarationOrigin.Plugin, is FirDeclarationOrigin.ScriptCustomization,
        is FirDeclarationOrigin.SubstitutionOverride, FirDeclarationOrigin.IntersectionOverride, FirDeclarationOrigin.Delegated,
        FirDeclarationOrigin.DynamicScope, FirDeclarationOrigin.SamConstructor, FirDeclarationOrigin.ImportedFromObjectOrStatic,
        FirDeclarationOrigin.WrappedIntegerOperator, FirDeclarationOrigin.ForeignValue,
        FirDeclarationOrigin.FromOtherReplSnippet -> Implementation.Unknown(symbol, origin)
    }
}

/**
 * The pairs of every function and property that objects of this class run. When this class supplies the members of the
 * `expect` class [expect], each of those members is also a promise of the member that matches it.
 */
context(context: CheckerContext)
fun FirClassSymbol<*>.memberPairs(expect: FirRegularClassSymbol? = matchedExpectClass()): List<MemberPair> =
    pairsOfMembersNamed(null, expect)

/** The pairs of [memberPairs] for the members with the name [only], or for every member when it is null. */
context(context: CheckerContext)
@OptIn(ScopeFunctionRequiresPrewarm::class)
private fun FirClassSymbol<*>.pairsOfMembersNamed(only: Name?, expect: FirRegularClassSymbol?): List<MemberPair> {
    val scope = unsubstitutedScope()
    val members = mutableListOf<Pair<FirCallableSymbol<*>, List<FirCallableSymbol<*>>>>()
    for (name in only?.let(::listOf) ?: scope.getCallableNames()) {
        scope.processFunctionsByName(name) { members += it to scope.getDirectOverriddenFunctions(it) }
        scope.processPropertiesByName(name) { if (it is FirPropertySymbol) members += it to scope.getDirectOverriddenProperties(it) }
    }
    val implementations = mutableMapOf<FirCallableSymbol<*>, Implementation>()
    val pairs = mutableListOf<MemberPair>()
    for ((member, overridden) in members) {
        val family = LinkedHashSet(member.overrideFamily()).apply { overridden.forEach { addAll(it.overrideFamily()) } }
        val declarations = family.written()
        val isWritten = member.origin == FirDeclarationOrigin.Source && member.getContainingClassSymbol() == this
        val implementation = if (isWritten) Implementation.Written(member) else implementationAmong(declarations.keys, member)
        implementations[member] = implementation
        val direct = (overridden + member).flatMap { if (it.isIntersectionOverride) it.directOverriddenSymbolsSafe() else listOf(it) }
            .filter { it != member }
            .mapTo(mutableSetOf()) { it.unwrapFakeOverrides() }
        val declaredFamily = if (implementation.described.getContainingClassSymbol() == this) emptySet()
            else implementation.described.overrideFamily().written().keys
        for ((promise, inSupertype) in declarations) {
            pairs += MemberPair(this, member, implementation, promise, inSupertype, isDirect = promise in direct, isExpect = false,
                isOverriddenWhereDeclared = promise in declaredFamily)
        }
    }
    if (expect == null) return pairs
    val expectScope = expect.unsubstitutedScope()
    fun pairWithExpected(expected: FirCallableSymbol<*>) {
        if (expected.unwrapFakeOverrides().getContainingClassSymbol() != expect) return
        val match = members.map { it.first }.filter { it.name == expected.name && it.hasShapeOf(expected) }
            .let { candidates -> candidates.singleOrNull() ?: candidates.singleOrNull { it.erasedInputs() == expected.erasedInputs() } }
        val implementation = match?.let(implementations::getValue) ?: Implementation.Unknown(expected, expected.origin)
        pairs += MemberPair(this, match ?: expected, implementation, expected, expected, isDirect = true, isExpect = true,
            isOverriddenWhereDeclared = false)
    }
    for (name in only?.let(::listOf) ?: expectScope.getCallableNames()) {
        expectScope.processFunctionsByName(name, ::pairWithExpected)
        expectScope.processPropertiesByName(name) { if (it is FirPropertySymbol) pairWithExpected(it) }
    }
    return pairs
}

/** The pairs of [memberPairs] for the member [this] of its class, or the pair of a top-level `actual` declaration. */
context(context: CheckerContext)
fun FirCallableSymbol<*>.pairsAsMember(): List<MemberPair> {
    val owner = getContainingClassSymbol() as? FirClassSymbol<*> ?: return listOfNotNull(actualPair())
    return owner.pairsOfMembersNamed(name, owner.matchedExpectClass()).filter { it.member == this }
}

/** The pair of this top-level `actual` declaration with its `expect` declaration; null for any other declaration. */
context(context: CheckerContext)
fun FirCallableSymbol<*>.actualPair(): MemberPair? {
    if (!isActual || getContainingClassSymbol() != null) return null
    val expect = getSingleMatchedExpectForActualOrNull() as? FirCallableSymbol<*> ?: return null
    return MemberPair(null, this, Implementation.Written(this), expect, expect, isDirect = true, isExpect = true,
        isOverriddenWhereDeclared = false)
}

/** The `expect` class whose members this `actual` class or type alias supplies. */
fun FirClassLikeSymbol<*>.matchedExpectClass(): FirRegularClassSymbol? =
    if (isActual) getSingleMatchedExpectForActualOrNull() as? FirRegularClassSymbol else null

/** The class whose members this class or type alias has. */
context(context: CheckerContext)
fun FirClassLikeSymbol<*>.suppliedClass(): FirClassSymbol<*>? = fullyExpandedClass(context.session)

private fun FirCallableSymbol<*>.hasShapeOf(other: FirCallableSymbol<*>): Boolean =
    (this is FirFunctionSymbol<*>) == (other is FirFunctionSymbol<*>) &&
        typeParameterSymbols.size == other.typeParameterSymbols.size &&
        contextParameterSymbols.size == other.contextParameterSymbols.size &&
        (receiverParameterSymbol == null) == (other.receiverParameterSymbol == null) &&
        (this as? FirFunctionSymbol<*>)?.valueParameterSymbols?.size == (other as? FirFunctionSymbol<*>)?.valueParameterSymbols?.size

context(context: CheckerContext)
private fun FirCallableSymbol<*>.erasedInputs(): List<ClassId?> =
    (listOf(receiverParameterSymbol?.resolvedType) + contextParameterSymbols.map { it.resolvedReturnType } +
        (this as? FirFunctionSymbol<*>)?.valueParameterSymbols.orEmpty().map { it.resolvedReturnType })
        .map { it?.fullyExpandedType()?.classId }
