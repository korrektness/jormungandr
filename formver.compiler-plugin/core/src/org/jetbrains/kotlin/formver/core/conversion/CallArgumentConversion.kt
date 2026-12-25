/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import org.jetbrains.kotlin.fir.declarations.utils.isInline
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirVarargArgumentsExpression
import org.jetbrains.kotlin.fir.expressions.impl.FirExpressionStub
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.scopes.overriddenFunctions
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.unwrapSubstitutionOverrides
import org.jetbrains.kotlin.formver.core.boundDispatchReceiver
import org.jetbrains.kotlin.formver.core.embeddings.callables.CallableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.callables.insertCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.InvocationOperand
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperandMode
import org.jetbrains.kotlin.formver.core.embeddings.expression.LambdaExp
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.blockOf
import org.jetbrains.kotlin.formver.core.embeddings.expression.toBlock
import org.jetbrains.kotlin.formver.core.embeddings.expression.underlyingVariable
import org.jetbrains.kotlin.formver.core.embeddings.expression.withType
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.carriesObject
import org.jetbrains.kotlin.formver.core.parameterArguments
import org.jetbrains.kotlin.formver.core.signatureParameterSymbols

private data class ArgumentBindings(
    val prelude: PersistentList<ExpEmbedding> = persistentListOf(),
    val operands: PersistentMap<SubstitutedArgument, BoundOperand> = persistentMapOf(),
) {
    val values: Map<SubstitutedArgument, ExpEmbedding> get() = operands.mapValues { it.value.stored }

    fun with(parameter: SubstitutedArgument, operand: BoundOperand) = ArgumentBindings(
        operand.declaration?.let { prelude.add(it) } ?: prelude, operands.put(parameter, operand),
    )

    /** As [with], for a copied receiver: its checks run now, and later reads use the variable that holds it. */
    fun withCopiedReceiver(operand: BoundOperand): ArgumentBindings {
        val bound = with(SubstitutedArgument.DispatchThis, operand)
        val root = operand.stored.underlyingVariable
        if (root == null || operand.stored.ignoringMetaNodes() is VariableEmbedding) return bound
        val variable = BoundOperand(null, root.withType(operand.stored.type), operand.deferredCheck)
        return ArgumentBindings(bound.prelude.add(operand.stored), bound.operands.put(SubstitutedArgument.DispatchThis, variable))
    }
}

private fun StmtConversionContext.convertMappedDefault(
    context: MethodContextFactory,
    expression: FirExpression,
    expected: ConeKotlinType,
): ExpEmbedding = withMethodCtx(context) { convertExpecting(expression, expected) }

/**
 * Inserts a call to [callee] whose arguments are named out of parameter order or left to their defaults.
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
fun StmtConversionContext.insertCallWithMappedArguments(
    call: FirFunctionCall,
    symbol: FirFunctionSymbol<*>,
    callee: CallableEmbedding,
    returnType: TypeEmbedding,
    callbackParameters: Set<Int> = emptySet(),
): ExpEmbedding {
    val original = symbol.unwrapSubstitutionOverrides()
    val generatedCopy = original.isGeneratedCopy
    val defaultSource = if (generatedCopy) original else symbol
    val arguments = call.parameterArguments(symbol)
    val readsCopyDefaults = generatedCopy && arguments.size < symbol.signatureParameterSymbols.size
    val receivers = listOfNotNull(
        call.boundDispatchReceiver?.let { SubstitutedArgument.DispatchThis to it },
        call.extensionReceiver?.let { SubstitutedArgument.ExtensionThis(checkNotNull(original.extensionReceiverSymbol)) to it },
    )
    val parameters = receivers.map { it.first } + symbol.signatureParameterSymbols.map { SubstitutedArgument.ValueParameter(it) }
    val formalTypes = parameters.zip(callee.callableType.formalArgTypes).toMap()

    val operands = receivers.map { (parameter, receiver) -> parameter to operandOf(call, receiver) } +
            arguments.map { (parameterSymbol, argument) ->
                val parameter = SubstitutedArgument.ValueParameter(parameterSymbol)
                val callbackIndex = if (callbackParameters.isEmpty()) -1 else symbol.valueParameterSymbols.indexOf(parameterSymbol)
                val operand = when {
                    callbackIndex in callbackParameters -> pureCallbackOperand(argument, symbol, callbackIndex)
                    argument is FirVarargArgumentsExpression -> varargOperand(call, argument, formalTypes.getValue(parameter))
                    else -> operandOf(call, argument)
                }
                val inlinedLambda = operand.value.ignoringMetaNodes() is LambdaExp && symbol.isInline && !parameterSymbol.isNoinline
                parameter to operand.copy(mayAssign = !inlinedLambda)
            }
    var bindings = ArgumentBindings()
    operands.forEachIndexed { index, (parameter, operand) ->
        val copiedReceiver = readsCopyDefaults && parameter == SubstitutedArgument.DispatchThis
        val bound = bindOperand(operand, operands.drop(index + 1).map { it.second }, formalTypes.getValue(parameter), copy = copiedReceiver)
        bindings = if (copiedReceiver) bindings.withCopiedReceiver(bound) else bindings.with(parameter, bound)
    }
    val receiver = bindings.operands[SubstitutedArgument.DispatchThis]
    if (readsCopyDefaults && receiver?.deferredCheck != null) {
        val checked = CallOperand(null, checkedValue(receiver))
        bindings = bindings.withCopiedReceiver(
            bindOperand(checked, type = formalTypes.getValue(SubstitutedArgument.DispatchThis), copy = true),
        )
    }
    val complete = bindDefaultArguments(bindings, call, symbol, original, defaultSource, formalTypes)
    val result = insertMappedCall(call, callee, parameters.map { checkedValue(complete.operands.getValue(it)) }, returnType)
    return if (complete.prelude.isEmpty()) result else complete.prelude.add(result).toBlock()
}

private fun StmtConversionContext.insertMappedCall(
    call: FirFunctionCall,
    callee: CallableEmbedding,
    arguments: List<ExpEmbedding>,
    returnType: TypeEmbedding,
): ExpEmbedding = withCallSite(call) { callee.insertCall(arguments, this, returnType) }

/** [function], or the function it overrides directly or transitively, whose parameter at [index] declares a default. */
private fun StmtConversionContext.defaultDeclaration(function: FirFunctionSymbol<*>, index: Int): FirFunctionSymbol<*>? {
    if (function.signatureParameterSymbols[index].hasDefaultValue) return function
    if (function !is FirNamedFunctionSymbol) return null
    val owner = function.getContainingClassSymbol() as? FirClassSymbol<*> ?: return null
    val overridden = function.overriddenFunctions(owner, session, checkerContext.scopeSession)
    return overridden.firstNotNullOfOrNull { defaultDeclaration(it.unwrapFakeOverrides(), index) }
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
    return blockOf(runUnmodelled(passed.map { InvocationOperand(it, OperandMode.Lend) }), value)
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
        val declaration = if (sourceParameter.fir.defaultValue != null) defaultSource else defaultDeclaration(original, index)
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
