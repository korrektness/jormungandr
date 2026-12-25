/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.utils.correspondingValueParameterFromPrimaryConstructor
import org.jetbrains.kotlin.fir.declarations.utils.isInlineOrValue
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.names.embedGetterName

/** Registers depth for an eligible default immutable getter and returns the fact known about its value, if any. */
internal fun ProgramConversionContext.immutableGetterFact(
    property: FirPropertySymbol, owner: FirRegularClassSymbol, receiver: ExpEmbedding, result: ExpEmbedding,
): ExpEmbedding? {
    if (property.storesPrimaryConstructorClassParameter(owner, session)) {
        typeResolver.constructorDepthGetters += property.embedGetterName(this)
    }
    return singletonValueFact(property, owner, result) ?: enumEntryValueFact(property, owner, receiver, result)
        ?: constantArraySizeFact(property, result)
}

private fun FirPropertySymbol.storesPrimaryConstructorClassParameter(owner: FirRegularClassSymbol, session: FirSession): Boolean {
    if (!owner.isOrdinarySourceClass()) return false
    val parameter = correspondingValueParameterFromPrimaryConstructor
        ?: (resolvedInitializer as? FirPropertyAccessExpression)?.toResolvedCallableSymbol() as? FirValueParameterSymbol
        ?: return false
    val constructor = parameter.containingDeclarationSymbol as? FirConstructorSymbol ?: return false
    if (!constructor.isPrimary || constructor.resolvedReturnType.toRegularClassSymbol(session) != owner) return false
    val parameterClass = parameter.resolvedReturnType.toRegularClassSymbol(session) ?: return false
    val fieldClass = resolvedReturnType.toRegularClassSymbol(session) ?: return false
    return parameterClass.isOrdinarySourceClass() && fieldClass.isOrdinarySourceClass()
}

internal fun FirRegularClassSymbol.isOrdinarySourceClass(): Boolean =
    origin == FirDeclarationOrigin.Source && classKind == ClassKind.CLASS && !isInlineOrValue
