/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.toAnnotationClassId
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.fir.resolve.providers.firProvider
import org.jetbrains.kotlin.fir.resolve.symbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.*
import org.jetbrains.kotlin.fir.types.*
import org.jetbrains.kotlin.fir.unwrapUseSiteSubstitutionOverrides
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.common.externalSpecificationSymbol
import org.jetbrains.kotlin.formver.common.externalSpecifications
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.isPure
import org.jetbrains.kotlin.formver.locality.plugin.locality
import org.jetbrains.kotlin.formver.uniqueness.attribute.uniquenessAttribute
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.StandardClassIds

private val pureTypeAnnotation = ClassId.topLevel(FqName("org.jetbrains.kotlin.formver.plugin.Pure"))
private val function1 = StandardClassIds.FunctionN(1)
private val invoke1 = CallableId(function1, Name.identifier("invoke"))

internal fun FirValueParameterSymbol.isPureCallback(session: FirSession): Boolean =
    resolvedReturnType.customAnnotations.any { it.toAnnotationClassId(session) == pureTypeAnnotation }

internal fun FirFunctionSymbol<*>.pureCallbackParameterIndices(session: FirSession): Set<Int> =
    unwrapUseSiteSubstitutionOverrides().valueParameterSymbols.mapIndexedNotNull { index, parameter ->
        index.takeIf { parameter.isPureCallback(session) }
    }.toSet()

private fun FirFunctionSymbol<*>.isTopLevelSource(): Boolean = this is FirNamedFunctionSymbol &&
        origin == FirDeclarationOrigin.Source && !callableId.isLocal && callableId.classId == null &&
        receiverParameterSymbol == null && contextParameterSymbols.isEmpty()

private fun ConeKotlinType.isCallbackValue(): Boolean = isInt ||
    this is ConeTypeParameterType && lookupTag.symbol.resolvedBounds.let { it.size == 1 && it.single().coneType.isNullableAny }

private fun ConeClassLikeType.isSupportedCallbackType(session: FirSession): Boolean {
    val isUnary = lookupTag.classId == function1 && typeArguments.size == 2
    val isPlain = !isMarkedNullable && receiverType(session) == null && isSharedCallbackType()
    return isUnary && isPlain && typeArguments.all {
        val part = it.type
        part != null && part.isCallbackValue() && part.isSharedCallbackType()
    }
}

internal fun FirFunctionSymbol<*>.checkPureCallbackParameters(session: FirSession) {
    val original = unwrapUseSiteSubstitutionOverrides()
    val parameters = original.valueParameterSymbols.filter { it.isPureCallback(session) }
    if (parameters.isEmpty()) return
    val external = session.externalSpecifications?.isSpecificationDeclaration(original) == true
    val supportedOwner = original.isTopLevelSource() && !original.resolvedStatus.isInline && !original.isPure(session)
    if (external) throw UnsupportedFeatureException(parameters.first().source, "@Pure callback parameter in an external model")
    for (parameter in parameters) {
        val type = parameter.resolvedReturnType as? ConeClassLikeType
        if (!supportedOwner || parameter.hasDefaultValue || type?.isSupportedCallbackType(session) != true) {
            throw UnsupportedFeatureException(parameter.source, "@Pure callback parameter ${parameter.name}")
        }
    }
}

private fun ConeKotlinType.isSharedCallbackType() = attributes.locality == null && attributes.uniquenessAttribute == null

internal fun StmtConversionContext.convertPureCallbackInvoke(call: FirFunctionCall): ExpEmbedding? {
    if (call.toResolvedCallableSymbol()?.callableId != invoke1) return null
    val receiver = call.dispatchReceiver as? FirPropertyAccessExpression ?: return null
    val parameter = receiver.toResolvedCallableSymbol() as? FirValueParameterSymbol ?: return null
    if (!parameter.isPureCallback(session)) return null
    val owner = (signature as? NamedFunctionSignature)?.symbol?.unwrapUseSiteSubstitutionOverrides()
    if (owner != parameter.containingDeclarationSymbol) {
        throw UnsupportedFeatureException(receiver.source, "@Pure callback ${parameter.name} outside its declaring function")
    }
    executionAudit.consume(receiver)
    val value = resolveParameter(parameter)
    val argument = convertArgumentOf(call, call.argumentList.arguments.single())
    return PureCallbackApplication(value, argument, embedType(call.resolvedType), call.resolvedType.isInt)
}

@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
private fun StmtConversionContext.callbackBody(expression: FirExpression): Pair<FirValueParameterSymbol, FirExpression> {
    fun unsupported(): Nothing = throw UnsupportedFeatureException(expression.source, "@Pure callback without a checked total body")
    val access = expression.unwrapArgument()
    val function = when (access) {
        is FirAnonymousFunctionExpression -> access.anonymousFunction
        is FirCallableReferenceAccess -> {
            val target = access.toResolvedCallableSymbol() as? FirNamedFunctionSymbol ?: unsupported()
            if (access.resolvedType.classId != StandardClassIds.KFunctionN(1)) unsupported()
            if (!target.isTopLevelSource() || !target.isPure(session) || target.externalSpecificationSymbol(session) != target) unsupported()
            val file = session.firProvider.getFirCallableContainerFile(target) ?: unsupported()
            if (file.declarations.any { it is FirProperty }) unsupported()
            target.fir
        }
        else -> unsupported()
    }
    val parameter = function.symbol.valueParameterSymbols.singleOrNull() ?: unsupported()
    if (function.receiverParameter != null || function.contextParameters.isNotEmpty()) unsupported()
    val statement = function.body?.statements?.singleOrNull() as? FirReturnExpression ?: unsupported()
    if (statement.target.labeledElement != function) unsupported()
    executionAudit.consume(access)
    return parameter to statement.result
}

private fun StmtConversionContext.checkedCallbackExpression(
    expression: FirExpression, parameter: FirValueParameterSymbol, input: VariableEmbedding, argumentSource: KtSourceElement?,
): ExpEmbedding = when (expression) {
    is FirLiteralExpression -> convert(expression)
    is FirPropertyAccessExpression -> if (expression.toResolvedCallableSymbol() == parameter) input else rejectedCallback(expression)
    is FirFunctionCall -> checkedCallbackIntOperation(expression, parameter, input, argumentSource)
    else -> rejectedCallback(expression)
}

private fun StmtConversionContext.checkedCallbackIntOperation(
    call: FirFunctionCall, parameter: FirValueParameterSymbol, input: VariableEmbedding, argumentSource: KtSourceElement?,
): ExpEmbedding {
    val id = call.toResolvedCallableSymbol()?.callableId ?: rejectedCallback(call)
    val left = call.dispatchReceiver ?: rejectedCallback(call)
    val right = call.argumentList.arguments.singleOrNull() ?: rejectedCallback(call)
    if (id.classId != StandardClassIds.Int || !left.resolvedType.isInt || !right.resolvedType.isInt) rejectedCallback(call)
    if (checksOverflow || session.overflowSites.isChecked(call)) {
        throw UnsupportedFeatureException(argumentSource, "checked integer arithmetic in a @Pure callback")
    }
    val operator = when (id.callableName.asString()) {
        "plus" -> OperatorExpEmbeddings.WrappingAddIntInt
        "minus" -> OperatorExpEmbeddings.WrappingSubIntInt
        "times" -> OperatorExpEmbeddings.WrappingMulIntInt
        "div" -> {
            val divisor = ((right as? FirLiteralExpression)?.embedding() as? IntLit)?.value
            if (divisor == null || divisor == 0 || divisor == -1) rejectedCallback(call)
            OperatorExpEmbeddings.DivIntInt
        }
        else -> rejectedCallback(call)
    }
    return operator(
        checkedCallbackExpression(left, parameter, input, argumentSource),
        checkedCallbackExpression(right, parameter, input, argumentSource),
    )
}

private fun rejectedCallback(expression: FirExpression): Nothing =
    throw UnsupportedFeatureException(expression.source, "@Pure callback body outside the total expression fragment")

internal fun StmtConversionContext.pureCallbackOperand(
    expression: FirExpression, callee: FirFunctionSymbol<*>, index: Int,
): CallOperand {
    val original = callee.unwrapUseSiteSubstitutionOverrides()
    val callback = checkedPureCallback(expression, original.valueParameterSymbols[index], callee.valueParameterSymbols[index].resolvedReturnType)
    return CallOperand(expression, callback)
}

private fun StmtConversionContext.checkedPureCallback(
    expression: FirExpression, formal: FirValueParameterSymbol, expected: ConeKotlinType,
): ExpEmbedding {
    val (parameter, body) = callbackBody(expression)
    val result = formal.resolvedReturnType.typeArguments.last().type!!
    val actual = expression.unwrapArgument().resolvedType
    val inputType = actual.typeArguments.firstOrNull()?.type ?: rejectedCallback(expression)
    val input = freshAnonVar(embedType(inputType))
    val output = checkedCallbackExpression(body, parameter, input, expression.unwrapArgument().source)
    val expectedResult = expected.typeArguments.last().type ?: rejectedCallback(expression)
    if (expectedResult.isUnit && output.type != UnitLit.type) rejectedCallback(expression)
    if (result.isInt && output.type != IntegerKind.Int.type) rejectedCallback(expression)
    val functionType = embedType(formal.resolvedReturnType)
    val callback = declareAnonVar(functionType, unconstrainedValue(functionType))
    val application = PureCallbackApplication(callback.variable, input, embedType(result), result.isInt)
    val equation = ForAllEmbedding(input, listOf(EqCmp(application, output)), listOf(application))
    return blockOf(callback, InhaleDirect(equation), callback.variable)
}
