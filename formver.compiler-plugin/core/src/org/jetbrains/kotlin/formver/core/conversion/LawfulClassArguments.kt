/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.isCastErased
import org.jetbrains.kotlin.fir.expressions.FirTypeOperatorCall
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.resolve.fullyExpandedType
import org.jetbrains.kotlin.fir.resolve.substitution.substitutorByMap
import org.jetbrains.kotlin.fir.resolve.symbol
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.types.*
import org.jetbrains.kotlin.formver.readonly.plugin.isLawfulEquality
import org.jetbrains.kotlin.name.ClassId

data class LawfulClassArgument(val owner: ClassId, val type: ConeKotlinType)

/** The non-star arguments of [type], including nested types, that must have known equality. */
fun lawfulClassArguments(type: ConeKotlinType, session: FirSession): List<LawfulClassArgument> = buildList {
    fun collect(type: ConeKotlinType) {
        when (val expanded = type.fullyExpandedType(session)) {
            is ConeErrorType -> Unit
            is ConeFlexibleType -> collect(expanded.lowerBound)
            is ConeDefinitelyNotNullType -> collect(expanded.original)
            is ConeIntersectionType -> expanded.intersectedTypes.forEach(::collect)
            is ConeClassLikeType -> {
                if (expanded.typeArguments.isEmpty()) return
                val parameters = expanded.toRegularClassSymbol(session)?.typeParameterSymbols.orEmpty()
                expanded.typeArguments.forEachIndexed { index, projection ->
                    val argument = projection.type ?: return@forEachIndexed
                    if (parameters.getOrNull(index)?.isLawfulEquality(session) == true && !argument.contains { it is ConeErrorType }) {
                        add(LawfulClassArgument(expanded.lookupTag.classId, argument))
                    }
                    collect(argument)
                }
            }
            else -> Unit
        }
    }
    collect(type)
}

/**
 * Whether SnaKt trusts [cast] to give a value of its target type. Such a cast is unchecked: neither the runtime check nor the
 * static type of the operand establishes the target. The target names a type parameter with `@LawfulEquality`, also in each
 * argument that must have known equality, including those in the bounds of the type parameters it names. Kotlin reports each
 * such cast as unchecked, except one inside a generic class to that class with its own type parameters as arguments.
 */
context(context: CheckerContext)
fun isTrustedLawfulCast(cast: FirTypeOperatorCall): Boolean {
    val target = cast.conversionTypeRef.coneType
    return target.namesLawfulTypeParameter(context.session) &&
            target.withParameterBounds().all { type ->
                lawfulClassArguments(type, context.session).all { it.type.namesLawfulTypeParameter(context.session) }
            } &&
            isUncheckedCast(cast.arguments.single().resolvedType, target)
}

context(context: CheckerContext)
private fun isUncheckedCast(operand: ConeKotlinType, target: ConeKotlinType): Boolean {
    val own = target.toRegularClassSymbol(context.session)?.typeParameterSymbols.orEmpty()
    val substitutor = substitutorByMap(own.associateWith { context.session.builtinTypes.nullableAnyType.coneType }, context.session)
    return isCastErased(substitutor.substituteOrSelf(operand), substitutor.substituteOrSelf(target))
}

/** This type and, transitively, the bounds of the type parameters it names. */
fun ConeKotlinType.withParameterBounds(): Set<ConeKotlinType> = buildSet {
    fun collect(type: ConeKotlinType) {
        if (!add(type)) return
        type.contains { part ->
            if (part is ConeTypeParameterType) part.lookupTag.symbol.resolvedBounds.forEach { collect(it.coneType) }
            false
        }
    }
    collect(this@withParameterBounds)
}

private fun ConeKotlinType.namesLawfulTypeParameter(session: FirSession): Boolean =
    contains { it is ConeTypeParameterType && it.isLawful(session) }

private fun ConeTypeParameterType.isLawful(session: FirSession): Boolean {
    val symbol = lookupTag.symbol
    return symbol.isLawfulEquality(session) ||
            symbol.resolvedBounds.any { (it.coneType.lowerBoundIfFlexible() as? ConeTypeParameterType)?.isLawful(session) == true }
}

/** Registers concrete equality for contracts that mention a type parameter of an instantiated receiver. */
internal fun ProgramConversionContext.registerLawfulClassArguments(type: ConeKotlinType) {
    lawfulClassArguments(type, session).forEach { registerFixedEquality(it.type) }
}
