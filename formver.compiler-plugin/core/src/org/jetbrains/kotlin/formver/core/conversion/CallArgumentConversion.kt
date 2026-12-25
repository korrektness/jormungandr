/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.core.embeddings.expression.ForgetOwned
import org.jetbrains.kotlin.formver.core.embeddings.expression.ForgetSharedState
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
import org.jetbrains.kotlin.formver.core.embeddings.expression.Assign
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.FieldModification
import org.jetbrains.kotlin.formver.core.embeddings.expression.InvokeFunctionObject
import org.jetbrains.kotlin.formver.core.embeddings.expression.LambdaExp
import org.jetbrains.kotlin.formver.core.embeddings.expression.MethodCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.subtree
import org.jetbrains.kotlin.formver.core.embeddings.expression.toBlock
import org.jetbrains.kotlin.formver.core.embeddings.expression.underlyingVariable
import org.jetbrains.kotlin.formver.core.embeddings.expression.withType
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.linearization.OwnedPath
import org.jetbrains.kotlin.formver.core.linearization.denotedPaths
import org.jetbrains.kotlin.formver.core.parameterArguments
import org.jetbrains.kotlin.formver.core.signatureParameterSymbols

private data class ArgumentBindings(
    val prelude: PersistentList<ExpEmbedding> = persistentListOf(),
    val values: PersistentMap<SubstitutedArgument, ExpEmbedding> = persistentMapOf(),
    val checks: PersistentMap<SubstitutedArgument, ConeKotlinType> = persistentMapOf(),
)

private fun StmtConversionContext.bindMappedArgument(
    bindings: ArgumentBindings,
    parameter: SubstitutedArgument,
    operand: CallOperand,
    formalType: TypeEmbedding,
    copyReceiver: Boolean = false,
    reassigned: Boolean = false,
): ArgumentBindings {
    val type = if (operand.deferredCheck == null) formalType else operand.value.type
    val (declaration, usage) = argumentDeclaration(operand.value, type, snapshotMutableReference = copyReceiver || reassigned)
    val root = if (copyReceiver) usage.underlyingVariable else null
    var prelude = if (declaration != null) bindings.prelude.add(declaration) else bindings.prelude
    val value = if (root != null && usage.ignoringMetaNodes() !is VariableEmbedding) {
        prelude = prelude.add(usage)
        root.withType(usage.type)
    } else usage
    val checks = if (operand.deferredCheck != null) bindings.checks.put(parameter, operand.deferredCheck)
    else bindings.checks.remove(parameter)
    return ArgumentBindings(prelude, bindings.values.put(parameter, value), checks)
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
 * empty array. Deferred null checks follow the defaults, except that a generated copy checks its receiver before reading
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

    val expected = call.declaredArgumentTypes(symbol)
    val operands = receivers.map { (parameter, receiver) ->
        val type = expected[receiver]
        val mayHold = parameter == SubstitutedArgument.DispatchThis || type == null || type.holdsArgument()
        parameter to operand(receiver, type).copy(mayHold = mayHold)
    } +
            arguments.map { (parameterSymbol, argument) ->
                val parameter = SubstitutedArgument.ValueParameter(parameterSymbol)
                val callbackIndex = if (callbackParameters.isEmpty()) -1 else symbol.valueParameterSymbols.indexOf(parameterSymbol)
                parameter to when {
                    callbackIndex in callbackParameters -> pureCallbackOperand(argument, symbol, callbackIndex)
                    argument is FirVarargArgumentsExpression ->
                        CallOperand(null, convertVarargArray(call, argument, formalTypes.getValue(parameter)))
                    else -> operand(argument, expected[argument])
                        .copy(mayHold = expected[argument]?.holdsArgument() != false)
                }
            }
    val runsWithArguments = operands.map { (parameter, operand) ->
        val inlinedLambda = operand.value.ignoringMetaNodes() is LambdaExp && symbol.isInline &&
                (parameter as? SubstitutedArgument.ValueParameter)?.symbol?.isNoinline == false
        operand.value.takeUnless { inlinedLambda }
    }
    var bindings = ArgumentBindings()
    operands.forEachIndexed { index, (parameter, operand) ->
        bindings = bindMappedArgument(bindings, parameter, operand, formalTypes.getValue(parameter),
            copyReceiver = readsCopyDefaults && parameter == SubstitutedArgument.DispatchThis,
            reassigned = needsCopy(operand, runsWithArguments.drop(index + 1).filterNotNull()))
    }
    if (readsCopyDefaults) {
        val dispatch = SubstitutedArgument.DispatchThis
        val check = bindings.checks[dispatch]
        if (check != null) {
            val checked = checkedCast(bindings.values.getValue(dispatch), embedType(check))
            bindings = bindMappedArgument(bindings, dispatch, CallOperand(null, checked), formalTypes.getValue(dispatch), copyReceiver = true)
        }
    }
    val complete = bindDefaultArguments(bindings, call, symbol, original, defaultSource, formalTypes)
    val checked = checkedBindings(complete)
    val result = insertMappedCall(call, callee, parameters.map { checked.getValue(it) }, returnType)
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

/** Whether evaluating the arguments may have stored another object at one of [paths]. */
private fun ArgumentBindings.mayHaveMoved(paths: List<OwnedPath>): Boolean {
    val roots = paths.map { it.root.name }.toSet()
    val readsProperty = paths.any { it.fields.isNotEmpty() }
    return prelude.asSequence().flatMap { it.subtree() }.any {
        it is Assign && it.lhs.name in roots ||
                readsProperty && (it is FieldModification && it.field.isUnique || it is MethodCall || it is InvokeFunctionObject)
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
    val paths = given.values.values.flatMap { it.denotedPaths() }
    return listOfNotNull(ForgetOwned(paths, given.mayHaveMoved(paths)).takeIf { paths.isNotEmpty() }, ForgetSharedState, value).toBlock()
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
        if (parameter in bindings.values) continue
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
        bindings = bindMappedArgument(bindings, parameter, CallOperand(null, value), type)
    }
    return bindings
}

private fun StmtConversionContext.checkedBindings(bindings: ArgumentBindings): PersistentMap<SubstitutedArgument, ExpEmbedding> {
    var checked = bindings.values
    for ((parameter, type) in bindings.checks) {
        checked = checked.put(parameter, checkedCast(checked.getValue(parameter), embedType(type)))
    }
    return checked
}
