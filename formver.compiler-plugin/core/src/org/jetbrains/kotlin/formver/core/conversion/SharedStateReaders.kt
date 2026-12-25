/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.descriptors.isInterface
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.directOverriddenSymbolsSafe
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.getSealedClassInheritors
import org.jetbrains.kotlin.fir.declarations.utils.hasBackingField
import org.jetbrains.kotlin.fir.declarations.utils.isAbstract
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.declarations.utils.isInner
import org.jetbrains.kotlin.fir.declarations.utils.isOverride
import org.jetbrains.kotlin.fir.declarations.utils.isSealed
import org.jetbrains.kotlin.fir.expressions.FirAnonymousObjectExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.resolve.defaultType
import org.jetbrains.kotlin.fir.resolve.fullyExpandedType
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.resolve.symbol
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirEnumEntrySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFieldSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertyAccessorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.types.*
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.unwrapUseSiteSubstitutionOverrides
import org.jetbrains.kotlin.formver.common.TrustedAssumption
import org.jetbrains.kotlin.formver.common.externalSpecifications
import org.jetbrains.kotlin.formver.core.annotationId
import org.jetbrains.kotlin.formver.core.embeddings.callables.CompleteFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.FunctionCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.RepresentationObserverCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.subtree
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.NothingTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.UnitTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.injectionOrNull
import org.jetbrains.kotlin.formver.core.isMapEntryValueObserver
import org.jetbrains.kotlin.formver.core.isObserver
import org.jetbrains.kotlin.formver.core.isObserverOrOverride
import org.jetbrains.kotlin.formver.core.isUnique
import org.jetbrains.kotlin.formver.core.signatureParameterSymbols
import org.jetbrains.kotlin.formver.locality.plugin.neverVerify
import org.jetbrains.kotlin.formver.locality.plugin.ownsDispatchReceiver
import org.jetbrains.kotlin.formver.uniqueness.plugin.Uniqueness
import org.jetbrains.kotlin.formver.uniqueness.plugin.isMarkedImmutable
import org.jetbrains.kotlin.formver.uniqueness.plugin.scopeUniqueness
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.PermExp
import org.jetbrains.kotlin.name.StandardClassIds

/**
 * The `@Pure` functions with one of [signatures] whose value may depend on any part of the shared state: those that
 * [mayReadSharedState] and have no converted [body], and those that call such a function.
 */
internal fun ProgramConversionContext.sharedStateReaders(
    signatures: Collection<CompleteFunctionSignature>, body: (SymbolicName) -> ExpEmbedding?,
): Set<SymbolicName> {
    val pure = signatures.filter { it.isPure }
    val readers = context(checkerContext) {
        pure.filter { signature ->
            body(signature.name) == null && signature.symbol?.mayReadSharedState { position ->
                typeResolver.pureArgumentTypes(signature.name, position).any(::mayLeadToSharedState)
            } == true
        }
    }.mapTo(mutableSetOf()) { it.name }
    if (readers.isEmpty()) return readers
    val calls = pure.associate { signature ->
        val expressions = signature.preconditions + signature.postconditions + listOfNotNull(body(signature.name))
        signature.name to expressions.flatMap { it.subtree() }.mapNotNull(typeResolver::calledFunction).toSet()
    }
    do {
        val added = readers.addAll(calls.filterValues { called -> called.any { it in readers } }.keys)
    } while (added)
    return readers
}

/** Whether a value of the static type [type] may lead to an object that can change. */
private fun ProgramConversionContext.mayLeadToSharedState(type: TypeEmbedding): Boolean {
    if (type.injectionOrNull != null || type.pretype == UnitTypeEmbedding || type.pretype == NothingTypeEmbedding) return false
    val symbol = (type.pretype as? ClassTypeEmbedding)?.let { typeResolver.classSymbols[it.name] } ?: return true
    return symbol.typeParameterSymbols.isNotEmpty() || SharedReach(session).reaches(symbol.defaultType(), owned = false)
}

/** The function that [exp] calls, if it is a call of a `@Pure` function: an override when the receiver's type selects one. */
private fun TypeResolver.calledFunction(exp: ExpEmbedding): SymbolicName? = when (exp) {
    is FunctionCall -> observedFunction(exp.function.name, exp.args)
    is RepresentationObserverCall -> exp.observer?.let { observedFunction(it.name, exp.args) }
    else -> null
}

private fun TypeResolver.observedFunction(name: SymbolicName, args: List<ExpEmbedding>): SymbolicName =
    (args.firstOrNull()?.type?.pretype as? ClassTypeEmbedding)?.let { observerBinding(it, name) }?.signature?.name ?: name

/** Whether [exp] is a call whose value depends on the version of the shared state. */
internal fun TypeResolver.readsSharedState(exp: ExpEmbedding): Boolean = calledFunction(exp)?.let { it in stateReaders } == true

/** The permission to the version of the shared state that [signature] requires, if its value depends on it. */
internal fun TypeResolver.sharedStateAccess(signature: NamedFunctionSignature): List<Exp> =
    if (signature.name in stateReaders) listOfNotNull(sharedColumns.versionAccess(PermExp.WildcardPerm())) else emptyList()

/**
 * Whether an argument of [this] `@Pure` function may lead to an object that the function does not own and that can change.
 * An observer, whose receiver the caller owns, and a member of an external model are trusted to read, of what they own,
 * only the state that they own. A specification function, the key or value of a map entry and a bundled model read no shared
 * state. A value parameter whose type is a type parameter counts only if [passesShared] says so of its position, unless the
 * function overrides another.
 */
context(context: CheckerContext)
internal fun FirFunctionSymbol<*>.mayReadSharedState(passesShared: (Int) -> Boolean = { true }): Boolean {
    val session = context.session
    val function = unwrapUseSiteSubstitutionOverrides()
    if (function.callableId?.packageName == annotationId("Pure").packageFqName || function.isMapEntryValueObserver(session)) return false
    val specifications = session.externalSpecifications
    val member = (function as? FirPropertyAccessorSymbol)?.propertySymbol ?: function
    val isModel = specifications?.isModel(member) == true
    val target = if (isModel) specifications.boundTarget(member) else null
    if (target != null && specifications?.bindingAssumption(target)?.kind == TrustedAssumption.Kind.BUNDLED_SPEC) return false
    val isObserver = member.isObserver() || member.isAbstract && member.isObserverOrOverride()
    val trustsOwned = !function.neverVerify(session) && (isObserver || isModel && member.getContainingClassSymbol() != null)
    val receiver = member.receiverParameterSymbol
    val receivers = listOfNotNull(
        member.dispatchReceiverType?.let { it to (function.ownsDispatchReceiver(session) || isObserver) },
        receiver?.let { it.resolvedType to it.isUnique() },
    )
    val parameters = receivers + function.signatureParameterSymbols.map { it.resolvedReturnType to it.isUnique() }
    return parameters.withIndex().any { (position, parameter) ->
        val (type, owned) = parameter
        when {
            owned && trustsOwned -> false
            type is ConeTypeParameterType && position >= receivers.size && !member.isOverride -> passesShared(position)
            else -> SharedReach(session).reaches(type, owned)
        }
    }
}

/**
 * Whether [this] `@Pure` function [mayReadSharedState] and has no body that a program converts. [passesShared] says whether a
 * call passes, for a parameter whose type is a type parameter, a value that may lead to an object that can change.
 */
@OptIn(SymbolInternals::class)
context(context: CheckerContext)
internal fun FirFunctionSymbol<*>.readsSharedStateWithoutBody(passesShared: Boolean): Boolean {
    val function = unwrapUseSiteSubstitutionOverrides().unwrapFakeOverrides()
    val converted = function.fir.body != null && !function.neverVerify(context.session) &&
        context.session.externalSpecifications?.isModel(function) != true
    return !converted && mayReadSharedState { passesShared }
}

/**
 * Whether [this] call passes a value that may lead to an object that can change. A value of a type parameter counts unless
 * [trustsTypeParameters] is set.
 */
internal fun FirFunctionCall.passesSharedValue(session: FirSession, trustsTypeParameters: Boolean): Boolean = arguments.any { argument ->
    val type = argument.resolvedType
    !(trustsTypeParameters && type is ConeTypeParameterType) && SharedReach(session).reaches(type, owned = false)
}

/** The observer that [this] overrides, if its value does not depend on the shared state. */
context(context: CheckerContext)
internal fun FirFunctionSymbol<*>.overriddenOutsideSharedState(): FirFunctionSymbol<*>? =
    directOverriddenSymbolsSafe().filterIsInstance<FirFunctionSymbol<*>>()
        .firstOrNull { it.isObserverOrOverride() && !it.mayReadSharedState() }

/** The search for an object that can change and that a value leads to. */
private class SharedReach(private val session: FirSession) {
    private val visited = mutableSetOf<Pair<FirRegularClassSymbol, Boolean>>()

    /**
     * Whether a value of [declared] may lead to such an object other than through what the function owns, where [owned] says
     * whether it owns the value.
     */
    fun reaches(declared: ConeKotlinType, owned: Boolean): Boolean = reaches(declared, owned, inClass = false)

    /** As above. A type parameter that occurs [inClass] stands for a type argument that is checked where it is given. */
    private fun reaches(declared: ConeKotlinType, owned: Boolean, inClass: Boolean): Boolean {
        val type = declared.fullyExpandedType(session).lowerBoundIfFlexible()
        if (type.isPlainValue || type.isNothing || type.isNullableNothing) return false
        if (type is ConeTypeParameterType) return !inClass
        val symbol = type.toRegularClassSymbol(session) ?: return true
        if (type.passesReaching(inClass)) return true
        if (type.isMarkedImmutable) return false
        if (type.isArrayType || type.isPrimitiveArray) return !owned
        return reachesFrom(symbol, owned)
    }

    private fun ConeKotlinType.passesReaching(inClass: Boolean): Boolean =
        typeArguments.any { it.type?.let { argument -> reaches(argument, owned = false, inClass) } != false }

    @OptIn(SymbolInternals::class)
    private fun reachesFrom(symbol: FirRegularClassSymbol, owned: Boolean): Boolean {
        if (!visited.add(symbol to owned)) return false
        if (symbol.isSealed) return symbol.fir.getSealedClassInheritors(session).any { id ->
            val inheritor = session.symbolProvider.getClassLikeSymbolByClassId(id) as? FirRegularClassSymbol
            inheritor == null || !inheritor.passesTypeParametersTo(symbol) || reachesFrom(inheritor, owned)
        }
        if (symbol.classKind == ClassKind.ENUM_CLASS) { if (symbol.mayHaveEntryBodies()) return true }
        else if (!symbol.isFinal) return true
        return storesReaching(symbol, owned)
    }

    @OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
    private fun FirRegularClassSymbol.mayHaveEntryBodies(): Boolean =
        if (origin != FirDeclarationOrigin.Source) !isFinal
        else declarationSymbols.filterIsInstance<FirEnumEntrySymbol>().any { entry ->
            val entryObject = (entry.fir.initializer as? FirAnonymousObjectExpression)?.anonymousObject
            entryObject?.declarations.orEmpty().any { it !is FirConstructor }
        }

    /** Whether the type arguments of a value of the sealed class [parent] fix those of [this] class below it. */
    private fun FirRegularClassSymbol.passesTypeParametersTo(parent: FirRegularClassSymbol): Boolean {
        val passed = resolvedSuperTypes.filter { it.toRegularClassSymbol(session) == parent }
            .flatMap { it.typeArguments.toList() }.mapNotNull { (it.type as? ConeTypeParameterType)?.lookupTag?.symbol }
        return passed.containsAll(typeParameterSymbols)
    }

    @OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
    private fun storesReaching(symbol: FirRegularClassSymbol, owned: Boolean): Boolean {
        if (symbol.classId == StandardClassIds.Any || symbol.classId == StandardClassIds.Enum) return false
        if (symbol.origin is FirDeclarationOrigin.Java || symbol.isInner || symbol.classId.isLocal) return true
        if (symbol.declarationSymbols.any { it is FirFieldSymbol }) return true
        val properties = symbol.declarationSymbols.filterIsInstance<FirPropertySymbol>()
        return properties.any { property ->
            when {
                property.hasDelegate -> true
                !property.fir.hasBackingField && symbol.origin != FirDeclarationOrigin.Library -> false
                property.isVar && !owned -> true
                else -> reaches(property.resolvedReturnType,
                    owned && property.resolvedReturnType.scopeUniqueness == Uniqueness.Unique, inClass = true)
            }
        } || symbol.resolvedSuperTypes.any { supertype ->
            val parent = supertype.toRegularClassSymbol(session) ?: return true
            !parent.classKind.isInterface && (supertype.passesReaching(inClass = true) || storesReaching(parent, owned))
        }
    }
}
