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
import org.jetbrains.kotlin.formver.common.CalleeModel
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.common.calleeModel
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
    executionAudit.evaluate(access)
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
    return evaluateOperands(listOf(operandOf(call, call.argumentList.arguments.single())))
        .around { (argument) -> callbackApplication(value, argument, call.resolvedType) }
}

/** The expression that [this] returns, if its body is a single return and it has no receiver or context parameters. */
private fun FirFunction.returnedExpression(): FirExpression? {
    if (receiverParameter != null || contextParameters.isNotEmpty()) return null
    val statement = body?.statements?.singleOrNull() as? FirReturnExpression ?: return null
    return statement.result.takeIf { statement.target.labeledElement == this }
}

/** What a callback can do with a function that it calls or refers to. */
private sealed interface CallbackTarget {
    data class Accepted(val function: FirFunction, val body: FirExpression) : CallbackTarget
    data class Rejected(val reason: String) : CallbackTarget
}

/** Accepts [target] if it is a source `@Pure` top-level function that returns one expression and runs no top-level initializer. */
@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
private fun StmtConversionContext.callbackTarget(target: FirCallableSymbol<*>?): CallbackTarget {
    if (target !is FirNamedFunctionSymbol || !target.isTopLevelSource()) {
        return CallbackTarget.Rejected("it is not a top-level source function without receiver and context parameters")
    }
    if (!target.isPure(session)) return CallbackTarget.Rejected("it is not @Pure")
    if (target.calleeModel(session) != CalleeModel.NONE) return CallbackTarget.Rejected("it has an external specification")
    val file = session.firProvider.getFirCallableContainerFile(target)
        ?: return CallbackTarget.Rejected("its file is not among the sources of this module")
    val property = file.declarations.firstNotNullOfOrNull { it as? FirProperty }
    if (property != null) return CallbackTarget.Rejected("its file declares the top-level property ${property.name}")
    val body = target.fir.returnedExpression() ?: return CallbackTarget.Rejected("its body is not a single returned expression")
    return CallbackTarget.Accepted(target.fir, body)
}

private fun StmtConversionContext.callbackBody(expression: FirExpression): Pair<FirValueParameterSymbol, FirExpression> {
    val access = expression.unwrapArgument()
    val (function, body) = when (access) {
        is FirAnonymousFunctionExpression -> access.anonymousFunction to
            (access.anonymousFunction.returnedExpression() ?: rejectedCallback(expression.source, "its body is not a single returned expression"))
        is FirCallableReferenceAccess -> referencedCallback(access, expression.source)
        else -> rejectedCallback(expression.source, "it is not a lambda, a function reference or a @Pure parameter")
    }
    val parameter = function.symbol.valueParameterSymbols.singleOrNull()
        ?: rejectedCallback(expression.source, "it has ${function.symbol.valueParameterSymbols.size.toLong()} parameters")
    executionAudit.consume(access)
    return parameter to body
}

private fun StmtConversionContext.referencedCallback(access: FirCallableReferenceAccess, source: KtSourceElement?): Pair<FirFunction, FirExpression> {
    val callee = access.toResolvedCallableSymbol()
    val description = "reference to ${callee?.callableId}"
    if (access.resolvedType.classId != StandardClassIds.KFunctionN(1)) {
        rejectedCallback(source, "$description: it has type ${access.resolvedType.renderReadable()}")
    }
    return when (val target = callbackTarget(callee)) {
        is CallbackTarget.Accepted -> target.function to target.body
        is CallbackTarget.Rejected -> rejectedCallback(source, "$description: ${target.reason}")
    }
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
    private fun rejected(expression: FirExpression, reason: String): Nothing {
        val function = expanded.lastOrNull()
        rejectedCallback(expandedCall ?: expression.source, if (function == null) reason else "in the body of ${function.callableId}, $reason")
    }

    private fun rejectedCall(call: FirFunctionCall, reason: String): Nothing =
        rejected(call, "call to ${call.toResolvedCallableSymbol()?.callableId}: $reason")

    fun convert(expression: FirExpression): ExpEmbedding = when (expression) {
        is FirLiteralExpression -> context.convert(expression)
        is FirPropertyAccessExpression -> parameters[expression.toResolvedCallableSymbol()]
            ?: rejected(expression, "read of ${expression.calleeReference.name}: it is not a parameter of the callback")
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
        else -> rejected(expression, "expression of type ${expression.resolvedType.renderReadable()} is not a literal, parameter, operator or call")
    }

    private fun comparison(expression: FirComparisonExpression): ExpEmbedding {
        val (left, right) = intOperands(expression.compareToCall)
        val operator = when (expression.operation) {
            FirOperation.LT -> OperatorExpEmbeddings.LtIntInt
            FirOperation.LT_EQ -> OperatorExpEmbeddings.LeIntInt
            FirOperation.GT -> OperatorExpEmbeddings.GtIntInt
            FirOperation.GT_EQ -> OperatorExpEmbeddings.GeIntInt
            else -> throw SnaktInternalException(expression.source, "Comparison has operation ${expression.operation}.")
        }
        return operator(convert(left), convert(right))
    }

    private fun intOperands(call: FirFunctionCall): Pair<FirExpression, FirExpression> {
        val operands = listOfNotNull(call.dispatchReceiver ?: call.extensionReceiver) + call.argumentList.arguments
        if (operands.size != 2 || !operands.all { it.resolvedType.isInt }) {
            rejectedCall(call, "its operand types are ${operands.renderTypes()}, not Int and Int")
        }
        return operands[0] to operands[1]
    }

    private fun List<FirExpression>.renderTypes(): String = joinToString(" and ") { it.resolvedType.renderReadable() }

    private fun equality(expression: FirEqualityOperatorCall): ExpEmbedding {
        val operands = expression.argumentList.arguments
        if (!operands.all { it.resolvedType.isInt } && !operands.all { it.resolvedType.isBoolean }) {
            rejected(expression, "`${expression.operation.operator}` on ${operands.renderTypes()}: the operands are not two Ints or two Booleans")
        }
        val (left, right) = operands.map(::convert)
        return when (expression.operation) {
            FirOperation.EQ -> EqCmp(left, right)
            FirOperation.NOT_EQ -> NeCmp(left, right)
            else -> rejected(expression, "`${expression.operation.operator}` on ${operands.renderTypes()}: only `==` and `!=` are supported")
        }
    }

    private fun call(call: FirFunctionCall): ExpEmbedding {
        val id = call.toResolvedCallableSymbol()?.callableId
        val receiver = call.dispatchReceiver
        return when {
            id?.classId == StandardClassIds.Int && receiver != null -> intOperation(call, id.callableName)
            id == booleanNot && receiver != null -> OperatorExpEmbeddings.Not(convert(receiver))
            else -> pureCall(call)
        }
    }

    private fun intOperation(call: FirFunctionCall, name: Name): ExpEmbedding {
        val operator = when (name.asString()) {
            "plus" -> OperatorExpEmbeddings.WrappingAddIntInt
            "minus" -> OperatorExpEmbeddings.WrappingSubIntInt
            "times" -> OperatorExpEmbeddings.WrappingMulIntInt
            "div" -> OperatorExpEmbeddings.DivIntInt
            else -> rejectedCall(call, "the supported Int operations are plus, minus, times and div")
        }
        val (left, right) = intOperands(call)
        if (operator == OperatorExpEmbeddings.DivIntInt) {
            val divisor = ((right as? FirLiteralExpression)?.embedding() as? IntLit)?.value
            if (divisor == null || divisor == 0 || divisor == -1) {
                rejectedCall(call, "the divisor is ${divisor ?: "not a literal"}")
            }
        }
        if (context.checksOverflow || context.session.overflowSites.isChecked(call)) {
            rejectedCallback(argumentSource, "call to ${call.toResolvedCallableSymbol()?.callableId}: its overflow is checked")
        }
        return operator(convert(left), convert(right))
    }

    private fun pureCall(call: FirFunctionCall): ExpEmbedding {
        val target = when (val target = context.callbackTarget(call.toResolvedCallableSymbol())) {
            is CallbackTarget.Accepted -> target
            is CallbackTarget.Rejected -> rejectedCall(call, target.reason)
        }
        val function = target.function
        if (function.symbol in expanded) rejectedCall(call, "it is recursive")
        val arguments = call.parameterArguments(function.symbol)
        if (arguments.size != function.valueParameters.size) {
            val passed = arguments.map { it.first }
            val omitted = function.valueParameters.map { it.symbol }.filter { it !in passed }
            rejectedCall(call, "it omits the argument for ${omitted.joinToString { it.name.asString() }}")
        }
        val values = arguments.associate { (parameter, argument) -> parameter to convert(argument.unwrapArgument()) }
        return CallbackExpressions(context, argumentSource, values, expanded + function.symbol, expandedCall ?: call.source).convert(target.body)
    }
}

private fun rejectedCallback(source: KtSourceElement?, reason: String): Nothing =
    throw UnsupportedFeatureException(source, "@Pure callback: $reason")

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
    val inputType = access.resolvedType.typeArguments.firstOrNull()?.type
        ?: rejectedCallback(expression.source, "its type ${access.resolvedType.renderReadable()} has no input type")
    val input = freshAnonVar(embedType(inputType))
    val output = CallbackExpressions(this, access.source, mapOf(parameter to input)).convert(body)
    fun rejectedResult(): Nothing =
        rejectedCallback(expression.source, "its body has type ${body.resolvedType.renderReadable()} for type ${expected.renderReadable()}")
    val expectedResult = expected.typeArguments.last().type ?: rejectedResult()
    if (expectedResult.isUnit && output.type != UnitLit.type) rejectedResult()
    if (result.callbackResult != PureCallbackResult.REFERENCE && output.type != embedType(result)) rejectedResult()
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
