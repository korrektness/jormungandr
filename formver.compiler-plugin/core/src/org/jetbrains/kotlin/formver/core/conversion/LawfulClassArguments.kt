/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.resolve.fullyExpandedType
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

/** Registers concrete equality for contracts that mention a type parameter of an instantiated receiver. */
internal fun ProgramConversionContext.registerLawfulClassArguments(type: ConeKotlinType) {
    lawfulClassArguments(type, session).forEach { registerFixedEquality(it.type) }
}
