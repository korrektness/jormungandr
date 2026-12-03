/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.fir.FirFunctionTarget
import org.jetbrains.kotlin.fir.declarations.FirAnonymousFunction
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirResolvePhase
import org.jetbrains.kotlin.fir.declarations.FirValueParameter
import org.jetbrains.kotlin.fir.declarations.builder.buildAnonymousFunction
import org.jetbrains.kotlin.fir.declarations.builder.buildValueParameter
import org.jetbrains.kotlin.fir.expressions.FirCallableReferenceAccess
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.buildResolvedArgumentList
import org.jetbrains.kotlin.fir.expressions.builder.buildBlock
import org.jetbrains.kotlin.fir.expressions.builder.buildFunctionCall
import org.jetbrains.kotlin.fir.expressions.builder.buildPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.builder.buildReturnExpression
import org.jetbrains.kotlin.fir.references.builder.buildResolvedNamedReference
import org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.toFirResolvedTypeRef
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.name.Name

/** The resolved forwarding lambda. A bound receiver is a captured value; an unbound receiver is the first parameter. */
@OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)
internal fun FirCallableReferenceAccess.referenceLambda(
    callee: FirFunctionSymbol<*>, inputs: List<ConeKotlinType>, resultType: ConeKotlinType, boundType: ConeKotlinType?,
): FirAnonymousFunction {
    val site = source
    val lambda = FirAnonymousFunctionSymbol()
    val returnTarget = FirFunctionTarget(null, isLambda = true)
    fun parameter(parameterName: String, type: ConeKotlinType) = buildValueParameter {
        source = site
        moduleData = callee.moduleData
        origin = FirDeclarationOrigin.Synthetic.FakeFunction
        resolvePhase = FirResolvePhase.BODY_RESOLVE
        name = Name.identifier(parameterName)
        symbol = FirValueParameterSymbol()
        containingDeclarationSymbol = lambda
        returnTypeRef = type.toFirResolvedTypeRef()
    }
    val parameters = inputs.mapIndexed { index, type -> parameter("arg$index", type) }
    fun access(parameter: FirValueParameter) = buildPropertyAccessExpression {
        source = site
        coneTypeOrNull = parameter.symbol.resolvedReturnType
        calleeReference = buildResolvedNamedReference {
            source = site
            name = parameter.name
            resolvedSymbol = parameter.symbol
        }
    }
    val hasReceiver = callee.dispatchReceiverType != null || callee.resolvedReceiverType != null
    val receiver = when {
        boundType != null -> access(parameter("receiver", boundType))
        hasReceiver -> access(
            parameters.firstOrNull()
                ?: throw SnaktInternalException(site, "Unbound reference to ${callee.callableId} has no receiver parameter")
        )
        else -> null
    }
    val arguments = linkedMapOf<FirExpression, FirValueParameter>()
    val operands = if (hasReceiver && boundType == null) parameters.drop(1) else parameters
    for ((parameter, formal) in operands.zip(callee.valueParameterSymbols)) arguments[access(parameter)] = formal.fir
    val call = buildFunctionCall {
        source = site
        coneTypeOrNull = resultType
        calleeReference = buildResolvedNamedReference {
            source = site
            name = this@referenceLambda.calleeReference.name
            resolvedSymbol = callee
        }
        explicitReceiver = receiver
        if (callee.dispatchReceiverType != null) dispatchReceiver = receiver else extensionReceiver = receiver
        argumentList = buildResolvedArgumentList(null, arguments)
        typeArguments.addAll(this@referenceLambda.typeArguments)
    }
    return buildAnonymousFunction {
        source = site
        moduleData = callee.moduleData
        origin = FirDeclarationOrigin.Synthetic.FakeFunction
        resolvePhase = FirResolvePhase.BODY_RESOLVE
        isLambda = true
        hasExplicitParameterList = true
        symbol = lambda
        valueParameters.addAll(parameters)
        returnTypeRef = resultType.toFirResolvedTypeRef()
        typeRef = resolvedType.toFirResolvedTypeRef()
        body = buildBlock {
            source = site
            coneTypeOrNull = resultType
            statements.add(buildReturnExpression {
                source = site
                target = returnTarget
                result = call
            })
        }
    }.also(returnTarget::bind)
}
