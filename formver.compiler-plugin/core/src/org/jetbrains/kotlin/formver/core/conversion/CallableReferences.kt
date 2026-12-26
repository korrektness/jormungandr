/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.core.embeddings.expression.OperandUse
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.expressions.FirCallableReferenceAccess
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.declarations.utils.isStatic
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.expressions.unwrapArgument
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.types.ConeFlexibleType
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.fir.types.isBasicFunctionOrKFunctionType
import org.jetbrains.kotlin.fir.types.isNullableNothing
import org.jetbrains.kotlin.fir.types.isUnit
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.types.type
import org.jetbrains.kotlin.formver.common.CalleeModel
import org.jetbrains.kotlin.formver.common.calleeModel
import org.jetbrains.kotlin.formver.uniqueness.plugin.isMarkedImmutable
import org.jetbrains.kotlin.formver.uniqueness.plugin.resolveImmutability
import org.jetbrains.kotlin.formver.common.Immutability
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.uniqueness.plugin.Uniqueness
import org.jetbrains.kotlin.formver.uniqueness.plugin.resolveUniqueness
import org.jetbrains.kotlin.formver.common.externalSpecificationSymbol
import org.jetbrains.kotlin.formver.common.isLibraryDeclaration
import org.jetbrains.kotlin.formver.core.isLemma
import org.jetbrains.kotlin.formver.core.contextAndExplicitArguments
import org.jetbrains.kotlin.formver.core.isBorrowed
import org.jetbrains.kotlin.formver.core.isUnique
import org.jetbrains.kotlin.formver.locality.plugin.locality
import org.jetbrains.kotlin.formver.locality.plugin.borrowsDispatchReceiver
import org.jetbrains.kotlin.formver.locality.plugin.ownsDispatchReceiver
import org.jetbrains.kotlin.formver.uniqueness.attribute.uniquenessAttribute
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.insertCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.CallableReferenceValue
import org.jetbrains.kotlin.formver.core.embeddings.expression.Cast
import org.jetbrains.kotlin.formver.core.embeddings.expression.Declare
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.UnitLit
import org.jetbrains.kotlin.formver.core.embeddings.expression.InvocationOperand
import org.jetbrains.kotlin.formver.core.embeddings.expression.blockOf
import org.jetbrains.kotlin.formver.core.embeddings.expression.toBlock
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.formver.readonly.plugin.lawfulTypeParameters
import org.jetbrains.kotlin.name.StandardClassIds

private val materializedUnitResult = Cast(UnitLit, UnitLit.type)

internal fun StmtConversionContext.convertCallableReference(reference: FirCallableReferenceAccess): CallableReferenceValue {
    val symbol = reference.toResolvedCallableSymbol()
    val target = symbol as? FirFunctionSymbol<*>
        ?: reference.unsupported("to ${symbol?.callableId ?: reference.calleeReference.name} resolves to no function")
    if (target.isLemma(session)) reference.unsupported("to the lemma ${target.callableId}")
    if (target.pureCallbackParameterIndices(session).isNotEmpty() ||
        target.externalSpecificationSymbol(session).pureCallbackParameterIndices(session).isNotEmpty()
    ) reference.unsupported("to ${target.callableId} has @Pure callback parameters")
    if (target.lawfulTypeParameters(session).isNotEmpty()) {
        reference.unsupported("to ${target.callableId} has a `@LawfulEquality` type parameter")
    }
    val signature = referenceSignature(reference, target)
    if (target is FirConstructorSymbol) registerLawfulClassArguments(signature.result)
    else if (target.dispatchReceiverType != null) {
        (signature.receiver?.resolvedType ?: signature.parameters.firstOrNull())?.let { registerLawfulClassArguments(it) }
    }
    val receiverType = signature.receiver?.resolvedType ?: signature.parameters.singleOrNull()
    val stringTrim = target.isStringTrim(receiverType, signature.result)
    val fileFromPath = target.isFileFromPath()
    if (stringTrim || fileFromPath) requireUnmodeledReferenceCall(target, reference)
    val capture = captureReferenceReceiver(signature)
    val materializable = when (target) {
        is FirConstructorSymbol -> signature.receiverTypes.isEmpty() && !signature.result.isUnit
        else -> !target.isLibraryDeclaration() && signature.receiverTypes.size == 1 &&
                (!signature.result.isUnit || target.resolvedReturnType.isUnit)
    }
    val lambda = if (!materializable) null else ({
        requireSharedAdapterInputs(signature)
        schedulableBodies?.adapter(reference) {
            reference.referenceLambda(target, signature.parameters, signature.result, signature.receiver?.resolvedType)
        }?.let { convertLambda(it, embedType(reference), capture?.variable) }
    })
    val callee = if (stringTrim || materializable) null else referenceTarget(reference, target, signature.targetArity, fileFromPath)
    val immutableInputs = target.immutableFormals(session).drop(if (capture == null) 0 else 1)
    return CallableReferenceValue(
        embedType(reference), reference.source, target.callableId.toString(), capture, immutableInputs, lambda,
    ) { args, expected ->
        val directTarget = if (materializable) referenceTarget(reference, target, signature.targetArity, fileFromPath) else callee
        invokeReferenceAdapter(signature, capture, args, expected, directTarget, fileFromPath)
    }
}

/** Whether this function or its external model takes each receiver and value parameter as `@Immutable`. */
private fun FirFunctionSymbol<*>.immutableFormals(session: FirSession): List<Boolean> {
    fun FirFunctionSymbol<*>.marks() = listOfNotNull(dispatchReceiverType, resolvedReceiverType).map { it.isMarkedImmutable } +
            valueParameterSymbols.map { it.resolvedReturnType.isMarkedImmutable }
    return marks().zip(externalSpecificationSymbol(session).marks()) { own, model -> own || model }
}

/**
 * Rejects one of [operands] that is neither immutable nor fresh where [immutable] says that the target of a reference takes it
 * as `@Immutable`. The function type that [site] calls or creates need not state the annotation.
 */
private fun StmtConversionContext.requireImmutableInputs(site: FirElement, operands: List<FirExpression>, immutable: List<Boolean>) {
    val mutable = operands.zip(immutable).firstOrNull { (operand, needed) ->
        needed && context(checkerContext) { operand.unwrapArgument().resolveImmutability() == Immutability.Mutable }
    } ?: return
    throw UnsupportedFeatureException(
        site.source, "callable reference passes a mutable value of type ${mutable.first.resolvedType} to an @Immutable formal",
    )
}

private data class ReferenceSignature(
    val reference: FirCallableReferenceAccess,
    val target: FirFunctionSymbol<*>,
    val receiverTypes: List<ConeKotlinType>,
    val receiver: FirExpression?,
    val parameters: List<ConeKotlinType>,
    val targetArity: Long,
    val result: ConeKotlinType,
)

private fun StmtConversionContext.requireSharedAdapterInputs(signature: ReferenceSignature) {
    val target = signature.target
    val extension = target.receiverParameterSymbol
    val restrictsDispatch = target.dispatchReceiverType != null &&
            (target.ownsDispatchReceiver(session) || target.borrowsDispatchReceiver(session))
    val restrictsExtension = extension != null && context(checkerContext) { extension.isUnique() || extension.isBorrowed() || extension.resolvedType.isMarkedImmutable }
    if (restrictsDispatch || restrictsExtension) {
        signature.reference.unsupported("to ${target.callableId} has an owned, borrowed or immutable receiver formal")
    }
    val formal = (target.valueParameterSymbols + target.externalSpecificationSymbol(session).valueParameterSymbols).firstOrNull {
        context(checkerContext) { it.isUnique() || it.isBorrowed() } || it.resolvedReturnType.isMarkedImmutable
    }
    if (formal != null) signature.reference.unsupported("to ${target.callableId} has owned, borrowed or immutable formal ${formal.name}")
    val input = signature.parameters.firstOrNull { it.attributes.uniquenessAttribute != null || it.attributes.locality != null }
    if (input != null) signature.reference.unsupported("to ${target.callableId} has owned or borrowed adapter input $input")
}

private fun StmtConversionContext.referenceSignature(reference: FirCallableReferenceAccess, target: FirFunctionSymbol<*>): ReferenceSignature {
    fun unsupported(reason: String): Nothing = reference.unsupported("to ${target.callableId} $reason")
    val functionType = reference.resolvedType
    unsupportedReferenceSignature(target, functionType)?.let { unsupported(it) }
    val receiverTypes = listOfNotNull(target.dispatchReceiverType, target.resolvedReceiverType)
    if (receiverTypes.size > 1) unsupported("has ${receiverTypes.size} receivers")
    val receiver = if (target.isStatic) null else reference.dispatchReceiver ?: reference.extensionReceiver
    val bound = receiver != null
    if (bound && receiverTypes.isEmpty()) unsupported("has a bound receiver but no receiver formal")
    val parameters = functionType.typeArguments.dropLast(1).map { it.type ?: unsupported("has a projected argument $it") }
    val targetArity = parameters.size.toLong() + if (bound) 1L else 0L
    val targetFormals = target.valueParameterSymbols.size.toLong() + receiverTypes.size.toLong()
    if (targetArity != targetFormals) unsupported("has adapter arity $targetArity and $targetFormals target formals")
    val result = functionType.typeArguments.lastOrNull()?.type ?: unsupported("has no result type in $functionType")
    return ReferenceSignature(reference, target, receiverTypes, receiver, parameters, targetArity, result)
}

private fun StmtConversionContext.captureReferenceReceiver(signature: ReferenceSignature): Declare? {
    val receiver = signature.receiver ?: return null
    val ownership = referenceOwnershipRestriction(signature.reference, listOf(receiver))
    if (ownership != null) signature.reference.unsupported("to ${signature.target.callableId} captures a receiver while $ownership")
    requireImmutableInputs(signature.reference, listOf(receiver), signature.target.immutableFormals(session))
    val value = convertExpecting(receiver, signature.receiverTypes.single())
    return declareAnonVar(value.type, value)
}

private fun StmtConversionContext.invokeReferenceAdapter(
    signature: ReferenceSignature,
    capture: Declare?,
    args: List<ExpEmbedding>,
    expected: TypeEmbedding,
    callee: NonInlineFunctionSignature?,
    fileFromPath: Boolean,
): ExpEmbedding {
    val target = signature.target
    val arity = signature.parameters.size
    if (args.size != arity) signature.reference.unsupported("to ${target.callableId} is invoked with ${args.size} arguments; expected $arity")
    val targetTypes = signature.receiverTypes + target.valueParameterSymbols.map { it.resolvedReturnType }
    val operands = (listOfNotNull(capture?.variable) + args).zip(targetTypes).map { (value, formal) ->
        CallOperand(null, value, formal.takeIf { value.type.isNullable && !embedType(it).isNullable })
    }
    val result = signature.result
    val call = evaluateOperands(operands).around { actual ->
        if (callee == null) blockOf(
            runUnmodelled(listOf(InvocationOperand(actual.single(), OperandUse(adapterOperandMode, denotes = null)))), unconstrainedValue(embedType(result)),
        )
        else if (fileFromPath) invokeFileReference(callee, actual.single(), embedType(target.resolvedReturnType))
        else callee.insertCall(actual, this, if (result.isUnit) callee.callableType.returnType else embedType(result))
    }
    return if (result.isUnit || expected == UnitLit.type) blockOf(call, materializedUnitResult) else call
}

private fun StmtConversionContext.unsupportedReferenceSignature(target: FirFunctionSymbol<*>, type: ConeKotlinType): String? = when {
    target.resolvedStatus.isSuspend -> "targets a suspend function"
    !type.isBasicFunctionOrKFunctionType(session) -> "has unsupported function type $type"
    target.callableId?.isLocal == true -> "targets a local function"
    target.contextParameterSymbols.isNotEmpty() -> "targets a function with context parameters"
    target.valueParameterSymbols.any { it.isVararg } -> "targets a function with a vararg formal"
    target.resolvedReturnType is ConeFlexibleType -> "has platform result type ${target.resolvedReturnType}"
    else -> null
}

private fun StmtConversionContext.invokeFileReference(
    callee: NonInlineFunctionSignature,
    path: ExpEmbedding,
    resultType: TypeEmbedding,
): ExpEmbedding {
    val checked = if (path.type.isNullable) checkedCast(path, path.type.getNonNullable()) else path
    return withoutExceptionalExits { callee.insertCall(listOf(checked), this, resultType) }
}

private fun FirCallableReferenceAccess.unsupported(reason: String): Nothing =
    throw UnsupportedFeatureException(source, "callable reference $reason")

/** On a String (not an arbitrary CharSequence), this overload invokes no user code. */
private fun FirFunctionSymbol<*>.isStringTrim(receiver: ConeKotlinType?, result: ConeKotlinType): Boolean {
    val id = callableId ?: return false
    if (!isLibraryDeclaration() || id.packageName != FqName("kotlin.text") || id.callableName.asString() != "trim") return false
    return valueParameterSymbols.isEmpty() && receiver?.classId == StandardClassIds.String && result.classId == StandardClassIds.String
}

private fun FirFunctionSymbol<*>.isFileFromPath(): Boolean {
    if (this !is FirConstructorSymbol || !isLibraryDeclaration()) return false
    return callableId?.classId == ClassId.topLevel(FqName("java.io.File")) &&
        valueParameterSymbols.singleOrNull()?.resolvedReturnType?.classId == StandardClassIds.String
}

private fun StmtConversionContext.referenceTarget(
    reference: FirCallableReferenceAccess,
    target: FirFunctionSymbol<*>,
    arity: Long,
    fileFromPath: Boolean,
): NonInlineFunctionSignature {
    val id = target.callableId
    if (target.isLibraryDeclaration() && !fileFromPath) reference.unsupported("to $id has no library reference adapter")
    val callee = embedAnyFunction(target) as? NonInlineFunctionSignature
        ?: reference.unsupported("to $id has no ordinary call model")
    if (callee.formalArgs.size.toLong() != arity) {
        reference.unsupported("to $id has ${callee.formalArgs.size} embedded formals and adapter arity $arity")
    }
    return callee
}

internal fun StmtConversionContext.convertExplicitReferenceInvocation(call: FirFunctionCall): ExpEmbedding? {
    if (call.calleeReference.name.asString() != "invoke") return null
    val symbol = call.toResolvedCallableSymbol() ?: return null
    val packageName = symbol.callableId?.packageName
    if (packageName != FqName("kotlin") && packageName != FqName("kotlin.reflect")) return null
    return call.dispatchReceiver?.let { convertReferenceInvocation(call, it) }
}

/** Finds a statically known callback without lowering a literal or its receiver until the result is called. */
internal fun StmtConversionContext.knownCallableReference(expression: FirExpression): (() -> CallableReferenceValue)? = when (expression) {
    is FirCallableReferenceAccess -> { { convertCallableReference(expression) } }
    is FirPropertyAccessExpression -> (expression.calleeReference.symbol as? FirPropertySymbol)
        ?.takeIf { it.isLocal && capturedAccess(it) == null }?.let(::resolveCallableReference)?.let { value ->
            { executionAudit.consume(expression); value }
        }
    else -> null
}

/** The result of [call], which passes [operands], converted to [arguments], to the target of [adapter]. */
internal fun StmtConversionContext.invokeCallableReference(
    call: FirElement,
    adapter: CallableReferenceValue,
    operands: List<FirExpression>,
    arguments: List<ExpEmbedding>,
    result: TypeEmbedding,
): ExpEmbedding {
    requireImmutableInputs(call, operands, adapter.immutableInputs)
    return withCallSite(call) { adapter.call(arguments, result, this) }
}

/** A built-in reference adapter is available only for a call with no bound external specification. */
internal fun StmtConversionContext.requireUnmodeledReferenceCall(callee: FirCallableSymbol<*>, call: FirElement) {
    if (callee.calleeModel(session) != CalleeModel.NONE) {
        throw UnsupportedFeatureException(call.source, "callable reference adapter for ${callee.callableId} with a bound external specification")
    }
}

/**
 * Callable adapters do not model ownership effects of the target in the caller's flow analysis, so no operand may
 * carry ownership: the target then reaches only shared values, which hold no path the caller owns.
 */
internal fun StmtConversionContext.requireSharedReferenceInvocation(call: FirFunctionCall, arguments: List<FirExpression>) {
    val restriction = referenceOwnershipRestriction(call, arguments) ?: return
    val callee = call.toResolvedCallableSymbol()?.callableId ?: call.calleeReference.name
    throw UnsupportedFeatureException(call.source, "callable reference invocation through $callee while $restriction")
}

private fun StmtConversionContext.referenceOwnershipRestriction(site: FirElement, operands: List<FirExpression>): String? {
    val analysis = ownershipFrame.analysis
    val index = operands.indexOfFirst { argument ->
        val operand = argument.unwrapArgument()
        !operand.resolvedType.isNullableNothing && (ownsReceiverBefore(site, operand) ||
            (analysis?.accessInput(site) == null && ownershipFrame.pathOf(operand) == null &&
                context(checkerContext) { operand.resolveUniqueness() == Uniqueness.Unique }))
    }
    if (index < 0) return null
    return "operand ${index.toLong() + 1L} of type ${operands[index].resolvedType} carries ownership"
}

internal fun StmtConversionContext.convertReferenceInvocation(call: FirFunctionCall, receiver: FirExpression): ExpEmbedding? {
    val reference = knownCallableReference(receiver) ?: return null
    val callee = checkNotNull(call.toResolvedCallableSymbol()) { "Callable reference invocation has no resolved ${call.calleeReference.name} callee" }
    requireUnmodeledReferenceCall(callee, call)
    val arguments = call.contextAndExplicitArguments
    requireSharedReferenceInvocation(call, arguments)
    val adapter = reference()
    executionAudit.evaluate(receiver)
    val operands = arguments.map { operandOf(call, it) }
    val snapshots = operands.takeIf { it.size > 1 }?.map { declareAnonVar(it.value.type, it.value) }.orEmpty()
    val inputs = if (snapshots.isEmpty()) operands else operands.zip(snapshots) { operand, saved ->
        operand.copy(value = saved.variable)
    }
    return blockOf(
        listOfNotNull(adapter.capture).toBlock(),
        snapshots.toBlock(),
        evaluateOperands(inputs).around { args -> invokeCallableReference(call, adapter.captured(), arguments, args, embedType(call)) },
    )
}
