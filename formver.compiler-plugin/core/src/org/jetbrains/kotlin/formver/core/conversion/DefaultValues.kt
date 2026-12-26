/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.FirValueParameter
import org.jetbrains.kotlin.fir.declarations.utils.isConst
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirLiteralExpression
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirResolvedQualifier
import org.jetbrains.kotlin.fir.expressions.impl.FirExpressionStub
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirEnumEntrySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.formver.core.embeddings.callables.FunctionSignatureImpl
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignatureImpl
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.buildConditions
import org.jetbrains.kotlin.formver.core.embeddings.callables.parameterVariables
import org.jetbrains.kotlin.formver.core.embeddings.expression.FunctionExp
import org.jetbrains.kotlin.formver.core.embeddings.expression.toBlock
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.names.CallableScope
import org.jetbrains.kotlin.formver.core.names.ClassKotlinName
import org.jetbrains.kotlin.formver.core.names.ClassScope
import org.jetbrains.kotlin.formver.core.names.PretypeName
import org.jetbrains.kotlin.formver.core.names.ScopedName
import org.jetbrains.kotlin.formver.core.names.embedName
import org.jetbrains.kotlin.formver.core.purity.checkNoSpecificationValues
import org.jetbrains.kotlin.formver.core.purity.checkSpecificationVarReads
import org.jetbrains.kotlin.name.FqName

/** The parameters of this function whose default value has something to verify. */
val FirFunction.parametersWithCheckedDefault: List<FirValueParameter>
    get() = valueParameters.filter { it.defaultValue?.isInert == false }

/** Whether the evaluation of this default value checks nothing and changes nothing. */
@OptIn(SymbolInternals::class)
internal val FirExpression.isInert: Boolean
    get() = when (this) {
        is FirLiteralExpression, is FirResolvedQualifier, is FirExpressionStub -> true
        is FirPropertyAccessExpression -> when (val symbol = toResolvedCallableSymbol()) {
            is FirValueParameterSymbol, is FirEnumEntrySymbol -> true
            is FirPropertySymbol -> symbol.fir.isConst
            else -> false
        }
        else -> false
    }

/**
 * Registers the default value of [parameter] of [function] as a method of its own. It assumes the types and the ownership of
 * the receivers and of the parameters before [parameter], which are all that a caller has evaluated, and none of the
 * preconditions of [function], which a call checks after it evaluates the default values.
 */
@OptIn(SymbolInternals::class)
fun ProgramConverter.registerDefaultValue(parameter: FirValueParameter, function: FirFunction) {
    fun register() = registerMethod(function, { uniquenessOutcomeOf(function).hasErrors }, isBody = false) {
        defaultValueMethod(parameter, function)
    }
    if (function is FirConstructor) {
        val owner = function.symbol.resolvedReturnType.toRegularClassSymbol(session)!!
        return initializing(owner, existing = emptyList()) { register() }
    }
    localCaptures.prepare(function)
    if (function is FirNamedFunction) lambdaRegistry.prepare(with(this) { SpecifiedLambda.collect(function) })
    register()
}

private fun ProgramConverter.defaultValueMethod(parameter: FirValueParameter, function: FirFunction): LambdaValueMethod {
    val symbol = function.symbol
    val signature = with(this) { symbol.defaultValueSignature(parameter) }
    val scope = bodyScope
    function.rejectUnsupportedBodyCaptures(function.source, pure = false, scope)
    val default = checkNotNull(parameter.defaultValue) { "${parameter.name} has no default value" }
    val context = createBodyConversionContext(symbol, signature, uniquenessOutcomeOf(function).analysis, scope,
        labelName = (function as? FirNamedFunction)?.name?.asString())
    val value = executionAudit.body(symbol, default) { context.convertExpecting(default, parameter.symbol.resolvedReturnType) }
    val body = FunctionExp(signature.signature, (scope?.entry(this, function).orEmpty() + value).toBlock(), checkNotNull(signature.returnTarget.label))
    checkVarReads(function) { body.checkSpecificationVarReads(it, this, typeResolver.pictures) }
    default.source?.let { body.checkNoSpecificationValues(it, this) }
    return LambdaValueMethod(signature.signature, signature.returnTarget, ConvertedMethodBody(body, signature.returnTarget, default.source))
}

context(converter: ProgramConversionContext)
private fun FirFunctionSymbol<*>.defaultValueSignature(parameter: FirValueParameter): SignatureWithTarget<NonInlineFunctionSignature> {
    val owner = embedName(converter)
    val name = ScopedName(
        ClassScope(CallableScope(owner.scope, owner.name), ClassKotlinName(FqName("Default"))), PretypeName(parameter.name.asString()),
    )
    val declared = toFunctionSignature().toNamedSignature(name).signature
    val evaluated = listOfNotNull(declared.dispatchReceiver, declared.extensionReceiver) +
        declared.parameterVariables(this).takeWhile { it.first != parameter.symbol }.map { it.second }
    val conditions = declared.buildConditions(converter.typeResolver) { userFunctionPreconditions(assumes = { it in evaluated }) }
    val target = converter.returnTargetProducer.getFresh(buildType { unit() })
    val method = FunctionSignatureImpl(
        declared.callableType, declared.dispatchReceiver, declared.extensionReceiver, declared.params, target.variable, isPure = false,
    )
    return SignatureWithTarget(NamedFunctionSignatureImpl(method, name, null), target).toNonInlineSignature(null)
        .toCompleteSignature(parameter.source) { addPreconditions(conditions.preconditions) }
}
