/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.common.hasUserModel
import org.jetbrains.kotlin.fir.declarations.FirAnonymousFunction
import org.jetbrains.kotlin.fir.types.isString
import org.jetbrains.kotlin.formver.core.contextAndExplicitArguments
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.declarations.utils.isFun
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.references.toResolvedSymbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.symbols.impl.*
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.core.isFormverFunctionNamed
import org.jetbrains.kotlin.formver.core.isLemma
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.common.UnsupportedReason
import org.jetbrains.kotlin.formver.common.externalSpecificationSymbol
import org.jetbrains.kotlin.formver.core.embeddings.callables.CallableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.callables.FullySpecialKotlinFunction
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.insertCall
import org.jetbrains.kotlin.formver.core.embeddings.callables.isVerifyFunction
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.functionCallArguments
import org.jetbrains.kotlin.formver.intrinsics.plugin.stringBuilderIntrinsic
import org.jetbrains.kotlin.formver.intrinsics.plugin.isPrimitiveArrayElementAccess
import org.jetbrains.kotlin.formver.intrinsics.plugin.isGenericArrayElementAccess
import org.jetbrains.kotlin.formver.intrinsics.plugin.isGenericArrayFactory
import org.jetbrains.kotlin.formver.intrinsics.plugin.arrayBulk
import org.jetbrains.kotlin.formver.locality.plugin.CallArgumentLocalitiesMapper
import org.jetbrains.kotlin.formver.locality.plugin.Locality
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.SpecialNames
import org.jetbrains.kotlin.formver.uniqueness.plugin.receiverRequiringModelOwnership

private typealias CallHandler = StmtConversionContext.(FirFunctionCall, FirFunctionSymbol<*>) -> ExpEmbedding?

/**
 * The special cases of function-call conversion, in precedence order, before [libraryModelHandlers]. The first handler
 * to return a result converts the call; a call that none takes is converted as an ordinary call.
 */
private val callHandlers: List<CallHandler> = listOf(
    { call, symbol ->
        if (!symbol.isFormverFunctionNamed("changes")) null
        else throw UnsupportedFeatureException(call.source, "`changes` that is not a statement of the function's `postconditions` block")
    },
    { call, symbol ->
        if (!symbol.isFormverFunctionNamed("exceptionalPostconditions")) null
        else if (call in exceptionalPostconditions) UnitLit
        else throw UnsupportedFeatureException(
            call.source, "`exceptionalPostconditions` outside the leading specification of a final, non-inline function"
        )
    },
    { call, _ -> liftedLambda(call)?.let { constructLambda(it) } },
    { call, symbol ->
        when (symbol.origin) {
            FirDeclarationOrigin.SamConstructor -> convertSamValue(call, call.arguments.singleOrNull())
            else -> convertExplicitReferenceInvocation(call)
        }
    },
    { call, symbol ->
        typeResolver.classLawExpansion?.takeIf { it.isOwnAccess(call) }?.let { convertOwnObserverCall(it, call, symbol) }
    },
    { call, symbol ->
        if (symbol.isFormverFunctionNamed("loopInvariants")) checkAfterConversion {
            if (!isAttachedLoopInvariants(call)) {
                reportUnsupportedFeature(
                    call.source, "`loopInvariants` that does not lead the body of a supported loop", UnsupportedReason.KOTLIN_CONSTRUCT,
                )
            }
        }
        null
    },
    { call, symbol -> if (symbol.isFormverFunctionNamed("proof")) convertProofBlock(call) else null },
    { call, _ -> convertPureCallbackInvoke(call) },
    { call, symbol -> convertCallThatOnlyRunsArgument(call, symbol) },
    { call, symbol -> convertComparableOrder(call, symbol) },
    { call, _ -> convertUnownedSpecifiedMember(call) },
    { call, symbol -> convertUnknownEqualityQuery(call, symbol) },
    { call, _ ->
        registerKeyEquality(call)
        null
    },
    { call, _ -> convertGetOrPut(call) },
)

/**
 * The conversions of the library callables that SnaKt models itself, in precedence order after [callHandlers]. A
 * callable with a user's external model skips them, so that its call gets the contract of that model.
 */
private val libraryModelHandlers: List<CallHandler> = listOf(
    { call, _ -> if (call.isGenericArrayElementAccess(session)) convertGenericArrayElementAccess(call) else null },
    { call, symbol -> if (symbol.isGenericArrayFactory(session)) convertGenericArrayFactory(call) else null },
    { call, symbol -> convertArrayOf(call, symbol) },
    { call, _ -> if (call.isPrimitiveArrayElementAccess(session)) convertPrimitiveArrayElementAccess(call) else null },
    { call, _ -> if (call.isPrimitiveArrayInit()) convertPrimitiveArrayInit(call) else null },
    { call, _ -> convertPropertyComponent(call) },
    { call, _ -> call.arrayBulk(session)?.let { convertArrayBulk(call, it) } },
    { call, symbol -> convertArraySearch(call, symbol) },
    { call, _ -> convertStdlibHof(call) },
    { call, _ -> convertRangeMembership(call) },
    { call, _ -> convertCoercion(call) },
    { call, _ -> convertFixedEqualityTest(call) },
    { call, _ -> convertHashCode(call) },
    { call, _ -> convertStringToString(call) },
    { call, symbol -> convertFloatingCall(call, symbol) },
    { call, symbol -> convertOwnerMarkQuery(call, symbol) },
    { call, _ -> convertMultisetIntrinsic(call) },
    { call, _ -> convertIterationSequenceIntrinsic(call) },
    { call, _ -> call.stringBuilderIntrinsic(session)?.let { convertStringBuilderIntrinsic(call, it) } },
)

internal fun convertFunctionCall(functionCall: FirFunctionCall, data: StmtConversionContext): ExpEmbedding {
    val symbol = functionCall.toResolvedCallableSymbol() as? FirFunctionSymbol<*>
        ?: throw NotImplementedError("Only functions are expected as callables of function calls, got ${functionCall.toResolvedCallableSymbol()}")
    val model = symbol.externalSpecificationSymbol(data.session)
    if (model != symbol && model.pureCallbackParameterIndices(data.session).isNotEmpty()) {
        throw UnsupportedFeatureException(functionCall.source, "call to an external model with @Pure callback parameters")
    }
    data.requireLawfulTypeArguments(functionCall, symbol)
    functionCall.dispatchReceiver?.let { data.registerLawfulClassArguments(it.resolvedType) }
    if (symbol is FirConstructorSymbol) {
        data.registerLawfulClassArguments(functionCall.resolvedType)
        data.recordAlwaysSharedConstruction(functionCall, symbol)
    }
    if (!symbol.isLemma(data.session)) {
        val converted = data.withDeferredToString(functionCall, convertCallOf(functionCall, data, symbol))
        val result = data.withOptionalUpperEnd(functionCall, data.convertsRangeMembership(functionCall, symbol), converted)
        val forgets = data.isSharedIteratorStep(functionCall) && !functionCall.callEffect(data.session).keepsSharedState
        return if (forgets) blockOf(ForgetSharedState, result) else data.frozenResult(functionCall, result)
    }
    val embedded = (data.embedAnyFunction(symbol) as? NamedFunctionSignature)?.symbol
    return LemmaCall(embedded ?: symbol, data.withoutExceptionalExits { convertCallOf(functionCall, this, symbol) })
}

/** A synthetic loop iterator obtained through the unchecked path may run source code at each step. */
@OptIn(SymbolInternals::class)
internal fun StmtConversionContext.isSharedIteratorStep(call: FirFunctionCall): Boolean {
    val access = call.dispatchReceiver as? FirPropertyAccessExpression ?: return false
    val iterator = access.toResolvedCallableSymbol() as? FirPropertySymbol ?: return false
    if (iterator.name != SpecialNames.ITERATOR) return false
    val initialization = iterator.resolvedInitializer as? FirFunctionCall ?: return false
    val factory = initialization.toResolvedCallableSymbol() ?: return false
    val receiver = context(checkerContext) { initialization.receiverRequiringModelOwnership(factory) } ?: return false
    return !isImmutable(receiver) && !ownsReceiverBefore(initialization, receiver)
}

private fun convertCallOf(functionCall: FirFunctionCall, data: StmtConversionContext, symbol: FirFunctionSymbol<*>): ExpEmbedding =
    (if (symbol.hasUserModel(data.session)) callHandlers else callHandlers + libraryModelHandlers)
        .firstNotNullOfOrNull { handler -> data.handler(functionCall, symbol) }
        ?: convertOrdinaryFunctionCall(functionCall, data, symbol)

/** Whether [this] lambda consists of one expression of type `String`, whose conversion to a message runs no code of the program. */
private fun FirAnonymousFunction.returnsOnlyString(): Boolean {
    val result = body?.statements?.singleOrNull()
    val value = if (result is FirReturnExpression) result.result else result as? FirExpression
    return value?.resolvedType?.isString == true
}

private fun convertOrdinaryFunctionCall(
    functionCall: FirFunctionCall,
    data: StmtConversionContext,
    symbol: FirFunctionSymbol<*>,
): ExpEmbedding {
    val id = symbol.callableId
    val isUnboundKotlinFunction = id.packageName == FqName("kotlin") && id.className == null && !symbol.hasUserModel(data.session)
    if (data.mayThrow() && isUnboundKotlinFunction) {
        if (id.callableName.asString() in listOf("require", "check")) {
            val mapping = functionCall.resolvedArgumentMapping
            val conditionArg = mapping?.entries?.singleOrNull { it.value.name.asString() == "value" }?.key
                ?: functionCall.arguments.first()
            val messageArg = mapping?.entries?.singleOrNull { it.value.name.asString() == "lazyMessage" }?.key
                ?: functionCall.arguments.getOrNull(1)
            val message = messageArg?.let { data.convert(it).ignoringMetaNodes() }
            if (message == null || message is LambdaExp) {
                data.executionAudit.evaluate(messageArg)
                val failure = Block {
                    if (message is LambdaExp) add(data.withCallSite(functionCall) { message.insertCall(emptyList(), this) })
                    val makesString = message is LambdaExp && !message.function.returnsOnlyString()
                    add(data.exceptionalExit(KotlinCondition.ExceptionSource.THROW, if (makesString) Effect.Unknown else throwEffect))
                }
                return data.evaluateOperands(listOf(data.operandOf(functionCall, conditionArg)))
                    .around { (condition) -> If(condition, UnitLit, failure, buildType { unit() }) }
            }
        }
        if (id.callableName.asString() == "error") {
            return data.evaluateOperands(functionCall.arguments.map { data.operandOf(functionCall, it) }).around { values ->
                Block {
                    addAll(values)
                    val makesString = functionCall.arguments.any { !it.resolvedType.isString }
                    add(data.exceptionalExit(KotlinCondition.ExceptionSource.THROW, if (makesString) Effect.Unknown else throwEffect))
                }
            }
        }
    }
    val callee = data.embedAnyFunction(symbol)
    data.reportOpaqueLibraryCall(functionCall, symbol, callee)
    val returnType = data.embedType(functionCall.resolvedType)
    val mappedParameters = functionCall.resolvedArgumentMapping?.values?.map { it.symbol }
    val passedPositionally = mappedParameters == null || mappedParameters == symbol.valueParameterSymbols ||
            // A special function reads omitted trailing arguments as absent.
            callee is FullySpecialKotlinFunction &&
            mappedParameters == symbol.valueParameterSymbols.take(mappedParameters.size)
    val callbackParameters = symbol.pureCallbackParameterIndices(data.session)
    if (!passedPositionally || callbackParameters.isNotEmpty()) {
        return data.insertCallWithMappedArguments(functionCall, symbol, callee, returnType, callbackParameters)
    }
    val operands = functionCall.functionCallArguments.withVarargsHandled(data, functionCall, callee)
    return data.evaluateOperands(operands).around { args ->
        val types = args.firstOrNull()?.let { data.assumeRehashedTypes(functionCall, symbol, it) }.orEmpty()
        val inserted = data.insertCallAt(functionCall, callee, args, returnType)
        if (types.isEmpty()) inserted else (types + inserted).toBlock()
    }
}

/** The arguments of [call] that its callee borrows, and so does not keep. */
internal fun StmtConversionContext.borrowedArguments(call: FirFunctionCall): Set<FirExpression> = context(checkerContext) {
    CallArgumentLocalitiesMapper.mapArgumentTypeFactsOf(call).filter { (_, locality) -> locality == Locality.Local }.mapTo(mutableSetOf()) { it.first }
}

internal fun convertImplicitInvoke(
    implicitInvokeCall: FirImplicitInvokeCall,
    data: StmtConversionContext,
): ExpEmbedding {
    data.convertPureCallbackInvoke(implicitInvokeCall)?.let { return it }
    if (implicitInvokeCall.dispatchReceiver?.resolvedType?.toRegularClassSymbol(data.session)?.isFun == true) {
        return convertFunctionCall(implicitInvokeCall, data)
    }
    implicitInvokeCall.dispatchReceiver?.let { data.convertReferenceInvocation(implicitInvokeCall, it) }?.let { return it }
    val receiver =
        implicitInvokeCall.dispatchReceiver as? FirPropertyAccessExpression ?: throw UnsupportedFeatureException(
            implicitInvokeCall.source, "implicit invoke on a receiver that is not a variable"
        )
    val returnType = data.embedType(implicitInvokeCall.resolvedType)
    val receiverSymbol = receiver.calleeReference.toResolvedSymbol<FirBasedSymbol<*>>()!!
    val arguments = implicitInvokeCall.contextAndExplicitArguments.withVarargsHandled(data, implicitInvokeCall, function = null)
    return when (val exp = data.localValue(receiverSymbol)) {
        is LambdaExp -> {
            data.executionAudit.consume(receiver)
            data.executionAudit.evaluate(receiver)
            data.evaluateOperands(arguments).around { args ->
                data.withCallSite(implicitInvokeCall, implicitInvokeCall.contextAndExplicitArguments) { exp.insertCall(args, this, returnType) }
            }
        }

        else -> {
            val operands = listOf(data.operandOf(implicitInvokeCall, receiver)) + arguments
            val lent = data.borrowedArguments(implicitInvokeCall)
            val borrowed = implicitInvokeCall.contextAndExplicitArguments.indices
                .filterTo(mutableSetOf()) { implicitInvokeCall.contextAndExplicitArguments[it] in lent }
            data.evaluateOperands(operands).around { values ->
                val written = listOf(receiver) + implicitInvokeCall.contextAndExplicitArguments
                data.invokeFunctionValue(
                    values.first(), values.drop(1), borrowed, returnType, implicitInvokeCall to written,
                    checkedInCaller = data.isInlinedParameterOfCheckedFunction(exp),
                )
            }
        }
    }
}

/** What the local variable or parameter [symbol] is bound to, or `null` for a member property and for a capture. */
internal fun StmtConversionContext.localValue(symbol: FirBasedSymbol<*>): ExpEmbedding? {
    val isMember = symbol is FirPropertySymbol && !symbol.isLocal
    return if (isMember || capturedAccess(symbol) != null) null else embedLocalSymbol(symbol).ignoringMetaNodes()
}

internal fun List<FirExpression>.withVarargsHandled(data: StmtConversionContext, call: FirElement, function: CallableEmbedding?) =
    flatMap { arg ->
        when {
            arg !is FirVarargArgumentsExpression -> listOf(data.operandOf(call, arg))
            function?.isVerifyFunction == true -> data.withNoScope { arg.arguments.map { operand(it, arg.coneElementTypeOrNull) } }
            else -> listOf(data.varargOperand(call, arg, data.embedType(arg.resolvedType)))
        }
    }
