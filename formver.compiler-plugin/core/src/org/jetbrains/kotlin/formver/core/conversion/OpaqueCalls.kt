/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.common.CalleeModel
import org.jetbrains.kotlin.formver.common.calleeModel
import org.jetbrains.kotlin.formver.core.embeddings.expression.ForgettingRead
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.impl.FirDefaultPropertyGetter
import org.jetbrains.kotlin.fir.declarations.utils.isStatic
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirGetClassCall
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirResolvedQualifier
import org.jetbrains.kotlin.fir.expressions.FirResolvedReifiedParameterReference
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFieldSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.types.ConeFlexibleType
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.isNothing
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.formver.common.Failure
import org.jetbrains.kotlin.formver.common.FailureKind
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.isLibraryDeclaration
import org.jetbrains.kotlin.formver.core.boundDispatchReceiver
import org.jetbrains.kotlin.formver.core.embeddings.callables.CallableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.insertCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.ForgetSharedState
import org.jetbrains.kotlin.formver.core.embeddings.expression.UnitLit
import org.jetbrains.kotlin.formver.core.embeddings.expression.UnmodeledEffect
import org.jetbrains.kotlin.formver.core.embeddings.expression.blockOf
import org.jetbrains.kotlin.formver.core.embeddings.expression.toBlock
import org.jetbrains.kotlin.formver.core.embeddings.properties.PropertyAccessEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.CustomGetter
import org.jetbrains.kotlin.formver.core.embeddings.properties.TopLevelPropertyAccess
import org.jetbrains.kotlin.formver.core.isPure
import org.jetbrains.kotlin.formver.core.names.SpecialPackages
import org.jetbrains.kotlin.formver.uniqueness.plugin.isCustom

/**
 * Whether [callee], from [ProgramConversionContext.embedAnyFunction] or a property's getter, is an opaque library
 * callable (SPECIFICATIONS.md, "Verification Control").
 */
internal fun ProgramConversionContext.isOpaqueLibraryCallable(callee: CallableEmbedding): Boolean {
    val signature = callee as? NonInlineFunctionSignature ?: return false
    val symbol = signature.symbol
    if (symbol != null && (!symbol.isOpaqueCandidate() || ContractDescriptionConversionVisitor(this, signature, symbol)
            .getPostconditions().isNotEmpty())) return false
    return signature.stdLibPreconditions(typeResolver).isEmpty() &&
        signature.stdLibPostconditions(signature.returns, typeResolver).isEmpty()
}

/** Whether this library callable may be opaque (SPECIFICATIONS.md, "Verification Control"); SnaKt's own are not. */
internal fun FirCallableSymbol<*>.isOpaqueCandidate(): Boolean {
    val declaration = unwrapFakeOverrides()
    return isLibraryDeclaration() && declaration !is FirConstructorSymbol &&
        !resolvedReturnType.isNothing &&
        declaration.callableId?.packageName?.pathSegments()?.map { it.asString() } != SpecialPackages.formver
}

/** Reports [call] of [symbol] as `OPAQUE_CALL` when [callee] is a library function without a model. */
internal fun StmtConversionContext.reportOpaqueLibraryCall(
    call: FirFunctionCall, symbol: FirFunctionSymbol<*>, callee: CallableEmbedding,
) {
    if (!isOpaqueLibraryCallable(callee)) return
    reportOpaqueCall(call.source, symbol, KotlinCondition.OpaqueReason.NO_MODEL)
}

/** Reports [access] as `OPAQUE_CALL` when it reads a library property without a model. */
internal fun StmtConversionContext.reportOpaqueLibraryRead(access: FirPropertyAccessExpression) {
    val symbol = access.toResolvedCallableSymbol() as? FirPropertySymbol ?: return
    if (symbol.isLocal || !symbol.isOpaqueCandidate() || symbol.calleeModel(session) != CalleeModel.NONE) return
    val getter = (embedProperty(symbol).getter as? CustomGetter)?.getterMethod ?: return
    if (!isOpaqueLibraryCallable(getter)) return
    reportOpaqueCall(access.source, symbol, KotlinCondition.OpaqueReason.READ_NO_MODEL)
}

/** Reads a property whose value does not depend on a receiver, or returns null for any other access. */
internal fun StmtConversionContext.convertReceiverlessRead(access: FirPropertyAccessExpression): ExpEmbedding? {
    val symbol = access.calleeReference.symbol
    if (symbol is FirPropertySymbol && symbol.resolvedStatus.isConst) {
        executionAudit.evaluate(access.dispatchReceiver)
        return convert(symbol.constantValue(session) ?: symbol.resolvedInitializer!!)
    }
    access.topLevelPropertySymbol()?.let { return convertTopLevelPropertyRead(it, access.source) }
    if (symbol is FirFieldSymbol && symbol.isStatic) {
        reportOpaqueCall(access.source, symbol, KotlinCondition.OpaqueReason.READ_NO_MODEL)
        return listOfNotNull(ForgetSharedState.takeUnless { symbol.accessKeepsSharedState(session) }, unconstrainedValue(embedType(symbol.resolvedReturnType))).toBlock()
    }
    return null
}

internal fun StmtConversionContext.reportOpaqueCall(
    source: KtSourceElement?, symbol: FirCallableSymbol<*>, reason: KotlinCondition.OpaqueReason,
) {
    val callee = symbol.callableId?.asSingleFqName()?.asString() ?: symbol.name.asString()
    reportWarning(Failure(FailureKind.OPAQUE_CALL, source, KotlinCondition.OpaqueCall(callee, reason)))
    if (symbol.isLibraryDeclaration()) trust.recordOpaqueLibraryCall(symbol)
}

/**
 * The access to the top-level [symbol] through calls of its accessors, when it is declared in source with a custom
 * accessor. A default accessor of such a property is a method without a body.
 */
internal fun StmtConversionContext.topLevelAccessorAccess(symbol: FirPropertySymbol): TopLevelPropertyAccess? {
    if (symbol.isLocal || symbol.dispatchReceiverType != null || symbol.receiverParameterSymbol != null) return null
    if (symbol.origin != FirDeclarationOrigin.Source || !symbol.isCustom) return null
    return TopLevelPropertyAccess(embedProperty(symbol), embedType(symbol.resolvedReturnType))
}

private fun FirPropertyAccessExpression.topLevelPropertySymbol(): FirPropertySymbol? =
    (calleeReference.symbol as? FirPropertySymbol)?.takeIf {
        !it.isLocal && it.contextParameterSymbols.isEmpty() && boundDispatchReceiver == null && extensionReceiver == null
    }

/**
 * A property without a receiver is read through its getter when the getter is pure or is a custom getter in source,
 * and as an unconstrained value of its type otherwise.
 */
@OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)
private fun StmtConversionContext.convertTopLevelPropertyRead(symbol: FirPropertySymbol, source: KtSourceElement?): ExpEmbedding {
    if (symbol.isPure(session) && symbol.getterSymbol?.fir?.body != null) {
        val read = embedAnyFunction(symbol.getterSymbol!!).insertCall(emptyList(), this)
        return if (symbol.accessKeepsSharedState(session)) read else ForgettingRead(read)
    }
    if (symbol.getterSymbol?.fir !is FirDefaultPropertyGetter) {
        topLevelAccessorAccess(symbol)?.let { return it.getValue(this) }
    }
    val reason = if (symbol.isLibraryDeclaration()) KotlinCondition.OpaqueReason.READ_NO_MODEL
        else KotlinCondition.OpaqueReason.TOP_LEVEL_PROPERTY
    reportOpaqueCall(source, symbol, reason)
    val value = unconstrainedValue(embedType(symbol.resolvedReturnType))
    return if (symbol.accessKeepsSharedState(session)) value else blockOf(ForgetSharedState, value)
}

/**
 * An access of the Java field [symbol] other than a static read: a read gives an arbitrary value of the field's type and
 * reports `OPAQUE_CALL`, and a write is dropped, as a write to shared state is. A null receiver of platform type throws.
 * An access of a field that may be volatile forgets the shared state. In a `@Pure` function a read of a field that is not
 * final is an effect, so that the function is reported as impure.
 * The receiver is converted by [convertReceiver] where Kotlin expects the field's declaring class.
 */
internal fun StmtConversionContext.javaFieldAccess(
    access: FirPropertyAccessExpression,
    symbol: FirFieldSymbol,
    convertReceiver: StmtConversionContext.(FirExpression, ConeKotlinType?) -> ExpEmbedding,
): PropertyAccessEmbedding {
    val receiver = access.dispatchReceiver?.takeIf { !symbol.isStatic }
    val evaluated = receiver?.let { convertReceiver(it, symbol.dispatchReceiverType) }
    return object : PropertyAccessEmbedding {
        override fun getValue(ctx: StmtConversionContext): ExpEmbedding {
            ctx.reportOpaqueCall(access.source, symbol, KotlinCondition.OpaqueReason.READ_NO_MODEL)
            val value = ctx.unconstrainedValue(ctx.embedType(symbol.resolvedReturnType))
            return listOfNotNull(
                evaluated, UnmodeledEffect.takeIf { ctx.signature.isPure && !symbol.isVal },
                ForgetSharedState.takeUnless { symbol.accessKeepsSharedState(ctx.session) }, value,
            ).toBlock()
        }

        override fun setValue(value: ExpEmbedding, ctx: StmtConversionContext): ExpEmbedding =
            listOfNotNull(
                evaluated, value, UnmodeledEffect, ForgetSharedState.takeUnless { symbol.accessKeepsSharedState(ctx.session) }, UnitLit,
            ).toBlock()
    }
}

/** `x::class` evaluates `x` and gives an arbitrary non-null value of its static type; `C::class` evaluates nothing. */
internal fun StmtConversionContext.convertGetClassCall(getClassCall: FirGetClassCall): ExpEmbedding {
    val value = unconstrainedValue(embedType(getClassCall.resolvedType))
    return when (val argument = getClassCall.argument) {
        is FirResolvedQualifier, is FirResolvedReifiedParameterReference -> value
        else -> listOf(convertExpecting(argument, (argument.resolvedType as? ConeFlexibleType)?.lowerBound), value).toBlock()
    }
}
