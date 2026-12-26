/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.KtFakeSourceElementKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.expressions.FirCheckedSafeCallSubject
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirJump
import org.jetbrains.kotlin.fir.expressions.FirLiteralExpression
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirSafeCallExpression
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.expressions.FirThrowExpression
import org.jetbrains.kotlin.fir.types.isNullLiteral
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.references.toResolvedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirReceiverParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.isNothing
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.unwrapUseSiteSubstitutionOverrides
import org.jetbrains.kotlin.formver.common.Immutability
import org.jetbrains.kotlin.formver.type.plugin.ExpressionTypeFactResolver
import org.jetbrains.kotlin.formver.type.plugin.TypeFactJudgment
import org.jetbrains.kotlin.formver.type.plugin.collectTails
import org.jetbrains.kotlin.formver.type.plugin.removeCast
import org.jetbrains.kotlin.formver.type.plugin.unwrapResolvedExpression
import org.jetbrains.kotlin.formver.uniqueness.attribute.immutabilityAttribute

/** Whether [this] type is annotated `@Immutable`. */
val ConeKotlinType.isMarkedImmutable: Boolean
    get() = attributes.immutabilityAttribute != null

internal val ConeKotlinType.declaredImmutability: Immutability
    get() = if (isMarkedImmutable) Immutability.Immutable else Immutability.Mutable

internal object ImmutabilityJudgment : TypeFactJudgment<Immutability> {
    override fun satisfies(requiredTypeFact: Immutability, actualTypeFact: Immutability): Boolean =
        requiredTypeFact == Immutability.Mutable || actualTypeFact != Immutability.Mutable
}

/**
 * Resolves whether [this] variable holds an immutable collection: as its written type states it, or, for a `val`
 * declared without a type, from its initializer.
 */
context(context: CheckerContext)
fun FirVariableSymbol<*>.resolveImmutability(): Immutability {
    if (this is FirPropertySymbol) {
        val declaration = unwrapUseSiteSubstitutionOverrides().unwrapFakeOverrides()
        if (declaration != this) return declaration.resolveImmutability()
    }
    if (this is FirValueParameterSymbol) postconditionResultType()?.let { return it.declaredImmutability }
    if (resolvedReturnTypeRef.source?.kind !is KtFakeSourceElementKind.ImplicitTypeRef) return resolvedReturnType.declaredImmutability
    if (!isVal || (this as? FirPropertySymbol)?.hasDelegate == true) return Immutability.Mutable
    val initializer = resolvedInitializer ?: return Immutability.Mutable
    return if (initializer.resolveImmutability() == Immutability.Immutable) Immutability.Immutable else Immutability.Mutable
}

/** Resolves whether the value of [this] is an immutable collection or a fresh one that can become immutable. */
context(context: CheckerContext)
fun FirExpression.resolveImmutability(): Immutability {
    val expression = unwrapResolvedExpression().removeCast()
    return expression.collectTails().map { it.resolveImmutability() }.reduceOrNull(::maxOf) ?: expression.resolveTerminalImmutability()
}

context(context: CheckerContext)
private fun FirExpression.resolveTerminalImmutability(): Immutability = when (this) {
    is FirFunctionCall -> resolveCallImmutability()
    is FirPropertyAccessExpression ->
        (calleeReference.symbol as? FirVariableSymbol<*>)?.resolveImmutability() ?: Immutability.Mutable
    is FirThisReceiverExpression ->
        (calleeReference.boundSymbol as? FirReceiverParameterSymbol)?.resolvedType?.declaredImmutability ?: Immutability.Mutable
    is FirSafeCallExpression -> (selector as? FirExpression)?.resolveImmutability() ?: Immutability.Mutable
    is FirCheckedSafeCallSubject -> Immutability.Mutable
    is FirLiteralExpression -> if (isNullLiteral) Immutability.Immutable else Immutability.Mutable
    is FirJump<*>, is FirThrowExpression -> Immutability.Immutable
    else -> Immutability.Mutable
}

context(context: CheckerContext)
private fun FirFunctionCall.resolveCallImmutability(): Immutability {
    if (resolvedType.isNothing) return Immutability.Immutable
    val target = calleeReference.toResolvedFunctionSymbol() ?: return Immutability.Mutable
    if (target is FirConstructorSymbol) return Immutability.Mutable
    if (target.unwrapUseSiteSubstitutionOverrides().unwrapFakeOverrides().resolvedReturnType.isMarkedImmutable) return Immutability.Immutable
    val freshWhateverTheReceiver = receiverRequiringModelOwnership(target) == null ||
            uncheckedModelResultUniqueness(target) == Uniqueness.Unique
    return if (freshWhateverTheReceiver && resolveCallResultUniqueness() == Uniqueness.Unique) Immutability.Fresh else Immutability.Mutable
}

internal object ExpressionImmutabilityResolver : ExpressionTypeFactResolver<Immutability> {
    context(context: CheckerContext)
    override fun resolveTypeFactOf(expression: FirExpression): Immutability = expression.resolveImmutability()
}
