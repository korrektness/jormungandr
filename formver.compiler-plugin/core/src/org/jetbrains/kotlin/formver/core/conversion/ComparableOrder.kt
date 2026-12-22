/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.hasAnnotation
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.unwrapArgument
import org.jetbrains.kotlin.fir.resolve.fullyExpandedType
import org.jetbrains.kotlin.fir.resolve.symbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.types.ConeClassLikeType
import org.jetbrains.kotlin.fir.types.ConeDefinitelyNotNullType
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.ConeTypeParameterType
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.types.type
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.expression.ComparableOrder
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.blockOf
import org.jetbrains.kotlin.formver.core.functionCallArguments
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.StandardClassIds

private val trustedComparableId = ClassId.topLevel(FqName("org.jetbrains.kotlin.formver.plugin.TrustedComparable"))
private val compareToId = CallableId(StandardClassIds.Comparable, Name.identifier("compareTo"))

internal fun FirFunctionSymbol<*>.trustsComparable(session: FirSession): Boolean = hasAnnotation(trustedComparableId, session)

private fun ConeKotlinType.comparedParameter(): ConeTypeParameterType? = when (this) {
    is ConeDefinitelyNotNullType -> original as? ConeTypeParameterType
    else -> this as? ConeTypeParameterType
}

internal fun StmtConversionContext.convertComparableOrder(call: FirFunctionCall, callee: FirFunctionSymbol<*>): ExpEmbedding? {
    if (callee.unwrapFakeOverrides().callableId != compareToId) return null
    val owner = specificationHolder ?: (signature as? NamedFunctionSignature)?.symbol ?: return null
    if (!owner.trustsComparable(session)) return null
    val operands = call.functionCallArguments
    val left = operands[0].resolvedType.comparedParameter() ?: return null
    val right = operands[1].unwrapArgument().resolvedType.comparedParameter() ?: return null
    if (left.isMarkedNullable || right.isMarkedNullable || left.lookupTag != right.lookupTag) return null
    if (left.lookupTag.symbol.resolvedBounds.none { bound ->
            val type = bound.coneType.fullyExpandedType(session) as? ConeClassLikeType
            type?.lookupTag?.classId == StandardClassIds.Comparable && !type.isMarkedNullable && type.typeArguments.single().type == left
        }) return null
    trust.recordComparable(owner)
    return evaluateOperands(operands.map { operandOf(call, it) }).around { (a, b) ->
        val (snapshot, receiver) = argumentDeclaration(a, a.type, snapshotMutableReference = true)
        val comparison = ComparableOrder(receiver, b)
        if (snapshot == null) comparison else blockOf(snapshot, comparison)
    }
}
