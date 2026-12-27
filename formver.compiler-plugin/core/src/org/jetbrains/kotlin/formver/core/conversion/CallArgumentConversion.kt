/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.core.embeddings.expression.OperandUse
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import org.jetbrains.kotlin.fir.declarations.utils.isInline
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirVarargArgumentsExpression
import org.jetbrains.kotlin.fir.expressions.impl.FirExpressionStub
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.core.defaultDeclaration
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.unwrapSubstitutionOverrides
import org.jetbrains.kotlin.formver.core.boundDispatchReceiver
import org.jetbrains.kotlin.formver.core.embeddings.callables.CallableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.callables.FullySpecialKotlinFunction
import org.jetbrains.kotlin.formver.core.embeddings.callables.isVerifyFunction
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.InvocationOperand
import org.jetbrains.kotlin.formver.core.embeddings.expression.LambdaExp
import org.jetbrains.kotlin.formver.core.embeddings.expression.blockOf
import org.jetbrains.kotlin.formver.core.embeddings.expression.toBlock
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.carriesObject
import org.jetbrains.kotlin.formver.core.parameterArguments
import org.jetbrains.kotlin.formver.core.signatureParameterSymbols

/** [written] is in evaluation order. [formal] includes the slots Kotlin fills with defaults. */
internal data class CallSlots(
    val written: List<Pair<SubstitutedArgument, FirExpression>>,
    val formal: List<SubstitutedArgument>,
) {
    val sources: List<FirExpression?> get() = written.toMap().let { bySlot -> formal.map { bySlot[it] } }
    val hasOmissions: Boolean get() = written.size < formal.size

    fun inFormalOrder(allowMissingTail: Boolean): Boolean =
        (allowMissingTail || !hasOmissions) && written.indices.all { written[it].first == formal[it] }
}

internal fun FirFunctionCall.callSlots(symbol: FirFunctionSymbol<*>): CallSlots {
    val receivers = listOfNotNull(
        boundDispatchReceiver?.let { SubstitutedArgument.DispatchThis to it },
        extensionReceiver?.let {
            SubstitutedArgument.ExtensionThis(checkNotNull(symbol.unwrapSubstitutionOverrides().extensionReceiverSymbol)) to it
        },
    )
    return CallSlots(
        receivers + parameterArguments(symbol).map { (parameter, expression) -> SubstitutedArgument.ValueParameter(parameter) to expression },
        receivers.map { it.first } + symbol.signatureParameterSymbols.map { SubstitutedArgument.ValueParameter(it) },
    )
}

internal fun StmtConversionContext.callOperand(call: FirFunctionCall, expression: FirExpression): CallOperand =
    if (expression is FirVarargArgumentsExpression) varargOperand(call, expression, embedType(expression.resolvedType))
    else operandOf(call, expression)

@OptIn(SymbolInternals::class)
private fun StmtConversionContext.writtenCallOperands(
    call: FirFunctionCall, symbol: FirFunctionSymbol<*>, slots: CallSlots, callbacks: Set<Int>, flattenVararg: Boolean,
): List<Pair<SubstitutedArgument, CallOperand>> = slots.written.flatMap { (slot, expression) ->
    if (flattenVararg && expression is FirVarargArgumentsExpression) {
        withNoScope { expression.arguments.map { slot to operand(it, expression.coneElementTypeOrNull) } }
    } else {
        val parameter = (slot as? SubstitutedArgument.ValueParameter)?.symbol
        val index = if (callbacks.isEmpty() || parameter == null) -1 else symbol.valueParameterSymbols.indexOf(parameter)
        val operand = if (index in callbacks) pureCallbackOperand(expression, symbol, index) else callOperand(call, expression)
        val inline = parameter != null && symbol.isInline && !parameter.isNoinline
        listOf(slot to if (parameter == null || inline) operand else operand.copy(mayAssign = true))
    }
}

private data class ArgumentBindings(
    val prelude: PersistentList<ExpEmbedding> = persistentListOf(),
    val operands: PersistentMap<SubstitutedArgument, BoundOperand> = persistentMapOf(),
) {
    val values: Map<SubstitutedArgument, ExpEmbedding> get() = operands.mapValues { it.value.stored }

    fun with(parameter: SubstitutedArgument, operand: BoundOperand): ArgumentBindings {
        var steps = prelude
        val value = operand.atEvaluation { steps = steps.add(it) }
        return ArgumentBindings(steps, operands.put(parameter, value))
    }
}

private fun StmtConversionContext.convertMappedDefault(
    context: MethodContextFactory,
    expression: FirExpression,
    expected: ConeKotlinType,
): ExpEmbedding = withMethodCtx(context) {
    withOldState(OldState.Current) { convertExpecting(expression, expected) }
}

/**
 * Passes the arguments of [callee] and their FIR sources to [use] in formal order. Generated arguments have no source.
 * [reuseReceiver] binds the receiver for an additional read before the invocation.
 *
 * The arguments are evaluated in Kotlin's order: receivers, context arguments, the explicit arguments as written, then
 * the default of each omitted parameter in parameter order; an omitted vararg parameter without a default receives an
 * empty array. The deferred null check of a dispatch receiver follows the defaults, except that a generated copy checks its receiver before reading
 * its properties for the defaults. Checks on a stable copy receiver are evaluated once, and the default reads and
 * call use the checked variable itself so that they retain its ownership path. Generated copy defaults are property
 * reads from the original FIR declaration, even when FIR substitutes the call signature. A default may read the parameters before it, so
 * it is converted with those parameters bound to the arguments already evaluated, and with the callee's uniqueness
 * facts, which own a path through a `@Unique` parameter. A default that the callee inherits from a function it overrides
 * is converted as written in that function, with that function's parameters bound and its uniqueness facts. An argument
 * omitted for a function compiled without its source
 * follows SPECIFICATIONS.md, "Inline functions and default arguments".
 */
@OptIn(SymbolInternals::class)
internal fun StmtConversionContext.evaluateCallArguments(
    call: FirFunctionCall,
    symbol: FirFunctionSymbol<*>,
    callee: CallableEmbedding,
    reuseReceiver: Boolean,
    use: (List<ExpEmbedding>, List<FirExpression?>) -> ExpEmbedding,
): ExpEmbedding {
    val slots = call.callSlots(symbol)
    val callbacks = symbol.pureCallbackParameterIndices(session)
    val operands = writtenCallOperands(call, symbol, slots, callbacks, flattenVararg = callee.isVerifyFunction)
    if (slots.inFormalOrder(allowMissingTail = callee is FullySpecialKotlinFunction) && callbacks.isEmpty() && !reuseReceiver) {
        return evaluateOperands(operands.map { it.second }).around { values -> use(values, operands.map { it.second.expression }) }
    }
    val original = symbol.unwrapSubstitutionOverrides()
    val defaultSource = if (original.isGeneratedCopy) original else symbol
    val readsCopyDefaults = original.isGeneratedCopy && slots.hasOmissions
    val formalTypes = slots.formal.zip(callee.callableType.formalArgTypes).toMap()
    var bindings = ArgumentBindings()
    operands.forEachIndexed { index, (parameter, operand) ->
        val copyReceiver = readsCopyDefaults && parameter == SubstitutedArgument.DispatchThis
        val type = if (slots.hasOmissions || callbacks.isNotEmpty()) formalTypes.getValue(parameter) else operand.value.type
        val bound = bindOperand(operand, operands.drop(index + 1).map { it.second }, type, copy = copyReceiver)
        bindings = bindings.with(parameter, bound)
    }
    val receiver = bindings.operands[SubstitutedArgument.DispatchThis]
    if (readsCopyDefaults && receiver?.deferredCheck != null) {
        val checked = CallOperand(null, checkedValue(receiver))
        bindings = bindings.with(
            SubstitutedArgument.DispatchThis, bindOperand(checked, type = formalTypes.getValue(SubstitutedArgument.DispatchThis), copy = true),
        )
    }
    val complete = if (!slots.hasOmissions) bindings
        else bindDefaultArguments(bindings, call, symbol, original, defaultSource, formalTypes)
    val result = use(slots.formal.map { checkedValue(complete.operands.getValue(it)) }, slots.sources)
    return if (complete.prelude.isEmpty()) result else complete.prelude.add(result).toBlock()
}

/** [values], bound to the receivers and value parameters of [declaration], which [symbol] overrides. */
private fun inheritedBindings(
    values: Map<SubstitutedArgument, ExpEmbedding>,
    symbol: FirFunctionSymbol<*>,
    original: FirFunctionSymbol<*>,
    declaration: FirFunctionSymbol<*>,
): Map<SubstitutedArgument, ExpEmbedding> = buildMap {
    values[SubstitutedArgument.DispatchThis]?.let { put(SubstitutedArgument.DispatchThis, it) }
    declaration.extensionReceiverSymbol?.let { receiver ->
        val bound = values.getValue(SubstitutedArgument.ExtensionThis(checkNotNull(original.extensionReceiverSymbol)))
        put(SubstitutedArgument.ExtensionThis(receiver), bound)
    }
    for ((formal, declared) in symbol.signatureParameterSymbols.zip(declaration.signatureParameterSymbols)) {
        values[SubstitutedArgument.ValueParameter(formal)]?.let { put(SubstitutedArgument.ValueParameter(declared), it) }
    }
}

/**
 * The value of an omitted argument of [callee] whose default value is compiled. Its evaluation may change every shared object and
 * the objects that the arguments [given] before it may be, unless [callee] belongs to the Kotlin library.
 */
private fun StmtConversionContext.compiledDefault(
    callee: FirFunctionSymbol<*>,
    type: TypeEmbedding,
    given: ArgumentBindings,
): ExpEmbedding {
    val isKotlin = callee.callableId?.packageName?.pathSegments()?.firstOrNull()?.asString() == "kotlin"
    val value = unconstrainedValue(type)
    if (isKotlin) return value
    val passed = given.values.values.filter { it.type.carriesObject && it.ignoringMetaNodes() !is LambdaExp }
    return blockOf(runUnmodelled(passed.map { InvocationOperand(it, OperandUse(defaultValueMode, denotes = null)) }), value)
}

@OptIn(SymbolInternals::class)
private fun StmtConversionContext.bindDefaultArguments(
    initial: ArgumentBindings,
    call: FirFunctionCall,
    symbol: FirFunctionSymbol<*>,
    original: FirFunctionSymbol<*>,
    defaultSource: FirFunctionSymbol<*>,
    formalTypes: Map<SubstitutedArgument, TypeEmbedding>,
): ArgumentBindings {
    var bindings = initial
    val calleeAnalysis = uniquenessAnalysisOf(symbol)
    for ((index, parameterSymbol) in symbol.signatureParameterSymbols.withIndex()) {
        val parameter = SubstitutedArgument.ValueParameter(parameterSymbol)
        if (parameter in bindings.operands) continue
        val sourceParameter = defaultSource.signatureParameterSymbols[index]
        val declaration = if (sourceParameter.fir.defaultValue != null) defaultSource
            else original.defaultDeclaration(index, session, checkerContext.scopeSession)
        val defaultValue = declaration?.signatureParameterSymbols?.get(index)?.fir?.defaultValue
        val type = formalTypes.getValue(parameter)
        val value = when (defaultValue) {
            null -> omittedArgument(call, parameterSymbol, type)
            is FirExpressionStub -> compiledDefault(symbol, type, bindings)
            else -> {
                val inherited = declaration != defaultSource
                val defaultCtx = MethodContextFactory(
                    signature,
                    InlineParameterResolver(
                        if (inherited) inheritedBindings(bindings.values, symbol, original, checkNotNull(declaration))
                        else bindings.values,
                        symbol.name.asString(),
                        defaultResolvedReturnTarget,
                    ),
                    ownershipFrame = ownershipFrame.forDefault(
                        if (inherited) uniquenessAnalysisOf(checkNotNull(declaration)) else calleeAnalysis,
                        call,
                        ownershipFrame.scopeWith(retrievePropertiesAndParameters().toList()),
                        signatureHoldsOwnership,
                    ),
                    parent = this,
                )
                convertMappedDefault(defaultCtx, defaultValue, parameterSymbol.resolvedReturnType)
            }
        }
        bindings = bindings.with(parameter, bindOperand(CallOperand(null, value), type = type))
    }
    return bindings
}
