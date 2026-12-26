/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.formver.common.CalleeModel
import org.jetbrains.kotlin.formver.common.calleeModel
import org.jetbrains.kotlin.formver.common.externalSpecifications
import org.jetbrains.kotlin.fir.resolve.lookupSuperTypes
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.formver.intrinsics.plugin.isArrayCopyFactory
import org.jetbrains.kotlin.formver.intrinsics.plugin.isGenericArrayFactory
import org.jetbrains.kotlin.formver.intrinsics.plugin.primitiveArrayClassIds

import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.common.externalSpecificationSymbol
import org.jetbrains.kotlin.fir.references.toResolvedFunctionSymbol
import org.jetbrains.kotlin.KtFakeSourceElementKind
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.declarations.FirAnonymousFunction
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.expressions.FirAnonymousFunctionExpression
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.expressions.unwrapArgument
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirReceiverParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.fir.types.ConeErrorType
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.expressions.FirCallableReferenceAccess
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.types.isSomeFunctionType
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.unwrapUseSiteSubstitutionOverrides
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.common.isLibraryDeclaration
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.util.OperatorNameConventions
import org.jetbrains.kotlin.formver.locality.plugin.borrowsDispatchReceiver
import org.jetbrains.kotlin.formver.locality.plugin.leavesDispatchReceiverUnused
import org.jetbrains.kotlin.formver.locality.plugin.ownsDispatchReceiver
import org.jetbrains.kotlin.formver.locality.plugin.receiverOwner
import org.jetbrains.kotlin.formver.readonly.plugin.postconditionsId
import org.jetbrains.kotlin.formver.type.plugin.SymbolTypeFactResolver
import org.jetbrains.kotlin.formver.type.plugin.collectTails
import org.jetbrains.kotlin.formver.type.plugin.removeCast
import org.jetbrains.kotlin.formver.type.plugin.unwrapResolvedExpression

fun FirReceiverParameterSymbol.resolveUniqueness(): Uniqueness =
    resolvedType.scopeUniqueness

/**
 * Resolves the uniqueness of the result of [this] function as its declaration states it, before any
 * substitution of type arguments. A constructor's result is
 * a fresh object, unique unless the construction lets it escape, its class [isAlwaysShared] or the constructor is one that
 * no model binds of a class that has a model.
 */
context(context: CheckerContext)
fun FirFunctionSymbol<*>.resolveResultUniqueness(): Uniqueness =
    if (this is FirConstructorSymbol) resolveConstructorResultUniqueness()
    else if (isGenericArrayFactory(context.session) || isArrayCopyFactory(context.session)) Uniqueness.Unique
    else externalSpecificationSymbol(context.session).unwrapUseSiteSubstitutionOverrides().unwrapFakeOverrides()
        .resolvedReturnType.scopeUniqueness

/**
 * Resolves the uniqueness of [this] constructor's result: as its `@ExternalConstructor` model declares it; `Shared`
 * for another constructor of a class that is externally modelled or has such a supertype, unless the class is a
 * primitive array, and of a class that [isAlwaysShared]; otherwise unique unless the construction lets the object escape.
 */
context(context: CheckerContext)
internal fun FirConstructorSymbol.resolveConstructorResultUniqueness(): Uniqueness {
    val model = externalSpecificationSymbol(context.session)
    return if (model != this) model.resolvedReturnType.scopeUniqueness
    else if (constructsModelledType(context.session) || constructsAlwaysShared(context.session)) Uniqueness.Shared
    else if (resolveConstructionEscape(context.session) == null) Uniqueness.Unique else Uniqueness.Shared
}

private fun FirConstructorSymbol.constructsModelledType(session: FirSession): Boolean {
    val classSymbol = resolvedReturnType.toRegularClassSymbol(session) ?: return false
    if (classSymbol.classId in primitiveArrayClassIds) return false
    return lookupSuperTypes(classSymbol, lookupInterfaces = true, deep = true, useSiteSession = session)
        .mapNotNull { it.toRegularClassSymbol(session) }
        .plus(classSymbol)
        .any { session.externalSpecifications?.modelClass(it) != null }
}

/**
 * Resolves the uniqueness of [this] variable: as its written type states it, or, for a variable declared without a
 * type, from its initializer. Use a property's type before substituting type arguments. An inferred top-level or
 * object property is shared, since any function can reach it.
 */
context(context: CheckerContext)
fun FirVariableSymbol<*>.resolveUniqueness(): Uniqueness {
    if (this is FirPropertySymbol) {
        val declaration = unwrapUseSiteSubstitutionOverrides().unwrapFakeOverrides()
        if (declaration != this) return declaration.resolveUniqueness()
    }

    if (resolvedReturnType is ConeErrorType) return Uniqueness.Shared

    if (this is FirValueParameterSymbol) {
        postconditionResultType()?.let { return it.scopeUniqueness }
    }

    if (resolvedReturnTypeRef.source?.kind !is KtFakeSourceElementKind.ImplicitTypeRef) {
        return resolvedReturnType.scopeUniqueness
    }

    if (this is FirPropertySymbol && isGloballyReachable()) return Uniqueness.Shared

    return resolvedInitializer?.resolveInitializerUniqueness() ?: Uniqueness.Shared
}

context(context: CheckerContext)
private fun FirPropertySymbol.isGloballyReachable(): Boolean {
    if (isLocal) return false
    val owner = callableId?.classId ?: return true
    if (owner.isLocal) return false
    return (context.session.symbolProvider.getClassLikeSymbolByClassId(owner) as? FirRegularClassSymbol)?.classKind == ClassKind.OBJECT
}

/**
 * Resolves the uniqueness that a local of inferred type takes from its initializer [this]: the join of the access
 * uniqueness of the paths it references and the result uniqueness of each function call among its tails. A
 * constructor call contributes nothing, so a local initialized from a constructor alone is Shared.
 */
context(context: CheckerContext)
private fun FirExpression.resolveInitializerUniqueness(): Uniqueness {
    val pathUniqueness = sequenceOf(this)
        .filter { it.resolveAccessState() != EmptyAccessState }
        .map { it.resolveAccessUniqueness() }
    val callUniquenesses = collectCallTails().map { it.resolveCallResultUniqueness() }
    return (pathUniqueness + callUniquenesses).reduceOrNull(Uniqueness::join) ?: Uniqueness.Shared
}

private fun FirExpression.collectCallTails(): Sequence<FirFunctionCall> {
    val expression = unwrapResolvedExpression().removeCast()
    val tails = expression.collectTails()
    if (tails.any()) return tails.flatMap { it.collectCallTails() }
    val call = expression as? FirFunctionCall ?: return emptySequence()
    return if (call.calleeReference.symbol is FirConstructorSymbol) emptySequence() else sequenceOf(call)
}

/**
 * The result type of the function whose `postconditions` lambda has [this] as its result parameter. Returns null when
 * [this] is not such a parameter.
 */
context(context: CheckerContext)
internal fun FirValueParameterSymbol.postconditionResultType(): ConeKotlinType? {
    val lambda = containingDeclarationSymbol as? FirAnonymousFunctionSymbol ?: return null
    val function = context.containingElements
        .lastOrNull { it is FirFunction && it !is FirAnonymousFunction } as? FirFunction ?: return null
    if (lambda !in function.collectPostconditionLambdas()) return null

    return function.returnTypeRef.coneType
}

private fun FirFunction.collectPostconditionLambdas(): Set<FirAnonymousFunctionSymbol> {
    val collector = PostconditionLambdaCollector()
    body?.accept(collector)
    return collector.result
}

private class PostconditionLambdaCollector : FirVisitorVoid() {
    private val lambdas = mutableSetOf<FirAnonymousFunctionSymbol>()
    val result: Set<FirAnonymousFunctionSymbol> get() = lambdas

    override fun visitElement(element: FirElement) {
        if (element is FirFunction && element !is FirAnonymousFunction) return
        if (element is FirFunctionCall && element.toResolvedCallableSymbol()?.callableId == postconditionsId) {
            for (argument in element.arguments) {
                val lambda = argument.unwrapArgument() as? FirAnonymousFunctionExpression ?: continue
                lambdas.add(lambda.anonymousFunction.symbol)
            }
        }
        element.acceptChildren(this)
    }
}

internal object ParameterUniquenessResolver: SymbolTypeFactResolver<Uniqueness, FirValueParameterSymbol> {
    context(context: CheckerContext)
    override fun resolveTypeFactOf(symbol: FirValueParameterSymbol): Uniqueness =
        symbol.externalSpecificationSymbol(context.session).resolvedReturnType.parameterUniqueness
}

private object VariableUniquenessResolver : SymbolTypeFactResolver<Uniqueness, FirVariableSymbol<*>> {
    context(context: CheckerContext)
    override fun resolveTypeFactOf(symbol: FirVariableSymbol<*>): Uniqueness =
        symbol.resolveUniqueness()
}

/**
 * Resolves the uniqueness [this] member function declares for its dispatch receiver: unique when it owns it, unknown
 * when it only borrows it, as for a parameter. A receiver the function leaves unused is shared.
 */
context(context: CheckerContext)
internal fun FirCallableSymbol<*>.resolveDispatchReceiverUniqueness(): Uniqueness =
    when {
        leavesDispatchReceiverUnused(context.session) -> Uniqueness.Shared
        ownsDispatchReceiver(context.session) -> Uniqueness.Unique
        borrowsDispatchReceiver(context.session) -> Uniqueness.Unknown
        else -> Uniqueness.Shared
    }

/**
 * Resolves the uniqueness of `this` of [this] class from the member function that binds it. `this` is shared outside
 * member functions, as under construction.
 */
context(context: CheckerContext)
internal fun FirClassSymbol<*>.resolveReceiverUniqueness(): Uniqueness {
    val owner = receiverOwner() as? FirFunction ?: return Uniqueness.Shared
    return if (owner is FirConstructor) Uniqueness.Shared else owner.symbol.resolveDispatchReceiverUniqueness()
}

context(context: CheckerContext)
fun FirBasedSymbol<*>.resolveDeclaredUniqueness(): Uniqueness =
    when (this) {
        is FirVariableSymbol<*> -> externalSpecificationSymbol(context.session).resolveUniqueness()
        is FirReceiverParameterSymbol -> externalSpecificationSymbol(context.session).resolveUniqueness()
        is FirClassSymbol<*> -> resolveReceiverUniqueness()
        // A callable reference captures a function as a value, which nothing owns.
        is FirFunctionSymbol<*> -> Uniqueness.Shared
        else -> throw SnaktInternalException(null, "No declared uniqueness for $this.")
    }

/**
 * Resolves the uniqueness of [this] call's result as the called declaration states it, so a result typed by a type
 * parameter is shared. A call through a known callable reference has the result of the referenced function, and a call
 * of a scope function that returns its callback's result has the result of that callback.
 */
context(context: CheckerContext)
internal fun FirFunctionCall.resolveCallResultUniqueness(): Uniqueness {
    // An unresolved callee is already a compiler error.
    val target = calleeReference.toResolvedFunctionSymbol() ?: return resolvedType.scopeUniqueness
    if (target.calleeModel(context.session) == CalleeModel.NONE) {
        if (invokesFunctionValue(target)) return dispatchReceiver.resolveFunctionValueResultUniqueness()
        if (target.returnsCallbackResult()) return callbackArgument(target).resolveCallbackResultUniqueness()
    }
    return target.resolveResultUniqueness()
}

context(context: CheckerContext)
private fun FirFunctionCall.invokesFunctionValue(target: FirFunctionSymbol<*>): Boolean =
    target.name == OperatorNameConventions.INVOKE &&
            dispatchReceiver?.resolvedType?.isSomeFunctionType(context.session) == true

private fun FirFunctionSymbol<*>.returnsCallbackResult(): Boolean =
    isLibraryDeclaration() && callableId in callbackResultFunctions

private fun FirFunctionCall.callbackArgument(target: FirFunctionSymbol<*>): FirExpression =
    checkNotNull(resolvedArgumentMapping) { "Missing resolved arguments for ${target.callableId}" }
        .entries.single { it.value.symbol == target.valueParameterSymbols.last() }.key

/** Resolves the result uniqueness of the function that [this] is known to hold, or `Shared` if none is known. */
context(context: CheckerContext)
private fun FirExpression?.resolveFunctionValueResultUniqueness(): Uniqueness = when (this) {
    is FirCallableReferenceAccess -> (calleeReference.symbol as? FirFunctionSymbol<*>)
        ?.takeIf { it !is FirConstructorSymbol }?.resolveResultUniqueness() ?: Uniqueness.Shared
    is FirPropertyAccessExpression -> (calleeReference.symbol as? FirPropertySymbol)
        ?.takeIf { it.isLocal && it.isVal && !it.hasDelegate }?.resolvedInitializer.resolveFunctionValueResultUniqueness()
    else -> Uniqueness.Shared
}

/** Resolves the result uniqueness of the callback [this], which is run in place. */
context(context: CheckerContext)
private fun FirExpression.resolveCallbackResultUniqueness(): Uniqueness {
    val callback = unwrapArgument()
    return if (callback is FirAnonymousFunctionExpression) callback.anonymousFunction.returnTypeRef.coneType.scopeUniqueness
    else callback.resolveFunctionValueResultUniqueness()
}

private val callbackResultFunctions =
    listOf("run", "let", "with", "context").map { CallableId(FqName("kotlin"), Name.identifier(it)) }
