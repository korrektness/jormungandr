/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.contracts.description.LogicOperationKind
import org.jetbrains.kotlin.descriptors.Visibilities
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.toAnnotationClassId
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.declarations.utils.isOverride
import org.jetbrains.kotlin.fir.declarations.utils.visibility
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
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
import org.jetbrains.kotlin.formver.core.parameterArguments
import org.jetbrains.kotlin.formver.locality.plugin.locality
import org.jetbrains.kotlin.formver.uniqueness.attribute.uniquenessAttribute
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.StandardClassIds

private val pureTypeAnnotation = ClassId.topLevel(FqName("org.jetbrains.kotlin.formver.plugin.Pure"))
private val function1 = StandardClassIds.FunctionN(1)
private val booleanNot = CallableId(StandardClassIds.Boolean, Name.identifier("not"))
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

/**
 * Whether every call that can reach this function names it, so that each caller sees which parameters are `@Pure`:
 * it is top-level, private to its class, or a member of a final class that overrides nothing.
 */
private fun FirFunctionSymbol<*>.isAlwaysCalledDirectly(): Boolean {
    if (isTopLevelSource()) return true
    if (this !is FirNamedFunctionSymbol || origin != FirDeclarationOrigin.Source || callableId.isLocal) return false
    if (receiverParameterSymbol != null || contextParameterSymbols.isNotEmpty() || isOverride) return false
    val owner = getContainingClassSymbol() as? FirRegularClassSymbol ?: return false
    return !owner.classId.isLocal && (visibility == Visibilities.Private || owner.isFinal)
}

private fun ConeKotlinType.isCallbackValue(): Boolean = isInt || isBoolean ||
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
    val supportedOwner = original.isAlwaysCalledDirectly() && !original.resolvedStatus.isInline && !original.isPure(session)
    if (external) throw UnsupportedFeatureException(parameters.first().source, "@Pure callback parameter in an external model")
    for (parameter in parameters) {
        val type = parameter.resolvedReturnType as? ConeClassLikeType
        if (!supportedOwner || parameter.hasDefaultValue || type?.isSupportedCallbackType(session) != true) {
            throw UnsupportedFeatureException(parameter.source, "@Pure callback parameter ${parameter.name}")
        }
    }
}

private fun ConeKotlinType.isSharedCallbackType() = attributes.locality == null && attributes.uniquenessAttribute == null

/** The value of the `@Pure` parameter that [access] reads, or null if it reads anything else. */
private fun StmtConversionContext.pureCallbackParameter(access: FirPropertyAccessExpression): Pair<FirValueParameterSymbol, ExpEmbedding>? {
    val parameter = access.toResolvedCallableSymbol() as? FirValueParameterSymbol ?: return null
    if (!parameter.isPureCallback(session)) return null
    val owner = (signature as? NamedFunctionSignature)?.symbol?.unwrapUseSiteSubstitutionOverrides()
    if (owner != parameter.containingDeclarationSymbol) {
        throw UnsupportedFeatureException(access.source, "@Pure callback ${parameter.name} outside its declaring function")
    }
    executionAudit.consume(access)
    return parameter to resolveParameter(parameter)
}

private val ConeKotlinType.callbackResult: PureCallbackResult
    get() = when {
        isInt -> PureCallbackResult.INT
        isBoolean -> PureCallbackResult.BOOLEAN
        else -> PureCallbackResult.REFERENCE
    }

private fun StmtConversionContext.callbackApplication(callback: ExpEmbedding, argument: ExpEmbedding, result: ConeKotlinType) =
    PureCallbackApplication(callback, argument, embedType(result), result.callbackResult)

internal fun StmtConversionContext.convertPureCallbackInvoke(call: FirFunctionCall): ExpEmbedding? {
    if (call.toResolvedCallableSymbol()?.callableId != invoke1) return null
    val receiver = call.dispatchReceiver as? FirPropertyAccessExpression ?: return null
    val (_, value) = pureCallbackParameter(receiver) ?: return null
    val argument = convertArgumentOf(call, call.argumentList.arguments.single())
    return callbackApplication(value, argument, call.resolvedType)
}

/** The expression that [this] returns, if its body is a single return and it has no receiver or context parameters. */
private fun FirFunction.returnedExpression(): FirExpression? {
    if (receiverParameter != null || contextParameters.isNotEmpty()) return null
    val statement = body?.statements?.singleOrNull() as? FirReturnExpression ?: return null
    return statement.result.takeIf { statement.target.labeledElement == this }
}

/** The declaration of [target], if it is a source `@Pure` top-level function that runs no top-level initializer. */
@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
private fun StmtConversionContext.pureTopLevelFunction(target: FirCallableSymbol<*>?): FirFunction? {
    if (target !is FirNamedFunctionSymbol || !target.isTopLevelSource() || !target.isPure(session)) return null
    if (target.externalSpecificationSymbol(session) != target) return null
    val file = session.firProvider.getFirCallableContainerFile(target) ?: return null
    return target.fir.takeIf { file.declarations.none { it is FirProperty } }
}

private fun StmtConversionContext.callbackBody(expression: FirExpression): Pair<FirValueParameterSymbol, FirExpression> {
    val access = expression.unwrapArgument()
    val function = when (access) {
        is FirAnonymousFunctionExpression -> access.anonymousFunction
        is FirCallableReferenceAccess ->
            pureTopLevelFunction(access.toResolvedCallableSymbol()).takeIf { access.resolvedType.classId == StandardClassIds.KFunctionN(1) }
        else -> null
    }
    val parameter = function?.symbol?.valueParameterSymbols?.singleOrNull()
    val body = function?.returnedExpression()
    if (parameter == null || body == null) {
        throw UnsupportedFeatureException(expression.source, "@Pure callback without a checked total body")
    }
    executionAudit.consume(access)
    return parameter to body
}

/**
 * Converts the total expression fragment of callback bodies. [parameters] holds the values of the parameters in scope,
 * [argumentSource] is the callback as the caller wrote it, and [expanded] are the functions whose bodies enclose the
 * expression. Inside such a body, rejections are reported at [expandedCall], the call in the callback that led there.
 */
private class CallbackExpressions(
    private val context: StmtConversionContext,
    private val argumentSource: KtSourceElement?,
    private val parameters: Map<FirValueParameterSymbol, ExpEmbedding>,
    private val expanded: Set<FirFunctionSymbol<*>> = emptySet(),
    private val expandedCall: KtSourceElement? = null,
) {
    private fun rejected(expression: FirExpression): Nothing = rejectedCallback(expandedCall ?: expression.source)

    fun convert(expression: FirExpression): ExpEmbedding = when (expression) {
        is FirLiteralExpression -> context.convert(expression)
        is FirPropertyAccessExpression -> parameters[expression.toResolvedCallableSymbol()] ?: rejected(expression)
        is FirComparisonExpression -> comparison(expression)
        is FirEqualityOperatorCall -> equality(expression)
        is FirBooleanOperatorExpression -> {
            val operator = when (expression.kind) {
                LogicOperationKind.AND -> OperatorExpEmbeddings.And
                LogicOperationKind.OR -> OperatorExpEmbeddings.Or
            }
            operator(convert(expression.leftOperand), convert(expression.rightOperand))
        }
        is FirFunctionCall -> call(expression)
        else -> rejected(expression)
    }

    private fun comparison(expression: FirComparisonExpression): ExpEmbedding {
        val left = expression.compareToCall.dispatchReceiver ?: rejected(expression)
        val right = expression.compareToCall.argumentList.arguments.singleOrNull() ?: rejected(expression)
        if (!left.resolvedType.isInt || !right.resolvedType.isInt) rejected(expression)
        val operator = when (expression.operation) {
            FirOperation.LT -> OperatorExpEmbeddings.LtIntInt
            FirOperation.LT_EQ -> OperatorExpEmbeddings.LeIntInt
            FirOperation.GT -> OperatorExpEmbeddings.GtIntInt
            FirOperation.GT_EQ -> OperatorExpEmbeddings.GeIntInt
            else -> rejected(expression)
        }
        return operator(convert(left), convert(right))
    }

    private fun equality(expression: FirEqualityOperatorCall): ExpEmbedding {
        val operands = expression.argumentList.arguments
        if (!operands.all { it.resolvedType.isInt } && !operands.all { it.resolvedType.isBoolean }) rejected(expression)
        val (left, right) = operands.map(::convert)
        return when (expression.operation) {
            FirOperation.EQ -> EqCmp(left, right)
            FirOperation.NOT_EQ -> NeCmp(left, right)
            else -> rejected(expression)
        }
    }

    private fun call(call: FirFunctionCall): ExpEmbedding {
        val id = call.toResolvedCallableSymbol()?.callableId
        val receiver = call.dispatchReceiver
        return when {
            id?.classId == StandardClassIds.Int && receiver != null -> intOperation(call, id.callableName, receiver)
            id == booleanNot && receiver != null -> OperatorExpEmbeddings.Not(convert(receiver))
            else -> pureCall(call)
        }
    }

    private fun intOperation(call: FirFunctionCall, name: Name, left: FirExpression): ExpEmbedding {
        val right = call.argumentList.arguments.singleOrNull() ?: rejected(call)
        if (!left.resolvedType.isInt || !right.resolvedType.isInt) rejected(call)
        val operator = when (name.asString()) {
            "plus" -> OperatorExpEmbeddings.WrappingAddIntInt
            "minus" -> OperatorExpEmbeddings.WrappingSubIntInt
            "times" -> OperatorExpEmbeddings.WrappingMulIntInt
            "div" -> {
                val divisor = ((right as? FirLiteralExpression)?.embedding() as? IntLit)?.value
                if (divisor == null || divisor == 0 || divisor == -1) rejected(call)
                OperatorExpEmbeddings.DivIntInt
            }
            else -> rejected(call)
        }
        if (context.checksOverflow || context.session.overflowSites.isChecked(call)) {
            throw UnsupportedFeatureException(argumentSource, "checked integer arithmetic in a @Pure callback")
        }
        return operator(convert(left), convert(right))
    }

    private fun pureCall(call: FirFunctionCall): ExpEmbedding {
        val target = call.toResolvedCallableSymbol()
        val source = expandedCall ?: call.source
        fun rejected(): Nothing = throw UnsupportedFeatureException(
            source, "call to ${target?.callableId} in a @Pure callback, which is not a @Pure top-level function with a checked total body",
        )
        val function = context.pureTopLevelFunction(target) ?: rejected()
        val body = function.returnedExpression() ?: rejected()
        if (function.symbol in expanded) rejected()
        val arguments = call.parameterArguments(function.symbol)
        if (arguments.size != function.valueParameters.size) rejected()
        val values = arguments.associate { (parameter, argument) -> parameter to convert(argument.unwrapArgument()) }
        return CallbackExpressions(context, argumentSource, values, expanded + function.symbol, source).convert(body)
    }
}

private fun rejectedCallback(source: KtSourceElement?): Nothing =
    throw UnsupportedFeatureException(source, "@Pure callback body outside the total expression fragment")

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
    val access = expression.unwrapArgument()
    val result = formal.resolvedReturnType.typeArguments.last().type!!
    (access as? FirPropertyAccessExpression)?.let(::pureCallbackParameter)?.let { (parameter, value) ->
        return forwardedCallback(value, parameter.resolvedReturnType, result)
    }
    val (parameter, body) = callbackBody(expression)
    val inputType = access.resolvedType.typeArguments.firstOrNull()?.type ?: rejectedCallback(expression.source)
    val input = freshAnonVar(embedType(inputType))
    val output = CallbackExpressions(this, access.source, mapOf(parameter to input)).convert(body)
    val expectedResult = expected.typeArguments.last().type ?: rejectedCallback(expression.source)
    if (expectedResult.isUnit && output.type != UnitLit.type) rejectedCallback(expression.source)
    if (result.callbackResult != PureCallbackResult.REFERENCE && output.type != embedType(result)) rejectedCallback(expression.source)
    val functionType = embedType(formal.resolvedReturnType)
    val callback = declareAnonVar(functionType, unconstrainedValue(functionType))
    val application = callbackApplication(callback.variable, input, result)
    return blockOf(callback, InhaleDirect(callbackEquation(input, application, output)), callback.variable)
}

private fun callbackEquation(input: VariableEmbedding, application: PureCallbackApplication, output: ExpEmbedding) =
    ForAllEmbedding(input, listOf(EqCmp(application, output)), listOf(application))

/**
 * Passes on [value], a `@Pure` parameter of type [actual], to a parameter with the declared result type [result]. When
 * the two types apply callbacks by different functions of the domain, the functions are equated on the inputs of [actual].
 */
private fun StmtConversionContext.forwardedCallback(value: ExpEmbedding, actual: ConeKotlinType, result: ConeKotlinType): ExpEmbedding {
    val (inputType, actualResult) = actual.typeArguments.map { it.type!! }
    if (actualResult.callbackResult == result.callbackResult) return value
    val input = freshAnonVar(embedType(inputType))
    val equation = callbackEquation(input, callbackApplication(value, input, result), callbackApplication(value, input, actualResult))
    return blockOf(InhaleDirect(equation), value)
}
