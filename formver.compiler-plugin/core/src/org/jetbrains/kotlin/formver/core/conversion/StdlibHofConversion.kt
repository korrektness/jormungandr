/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.expressions.FirAnonymousFunctionExpression
import org.jetbrains.kotlin.fir.expressions.FirBlock
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.unwrapArgument
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.references.toResolvedSymbol
import org.jetbrains.kotlin.fir.references.toResolvedValueParameterSymbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.types.isString
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.core.isFormverFunctionNamed
import org.jetbrains.kotlin.formver.core.parameterArguments
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.AddIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.And
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.GeIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.LeIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.LtIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.Or
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.StringGet
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.StringLength
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.embeddings.types.nullableAny
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.Implies
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.Not
import org.jetbrains.kotlin.formver.intrinsics.plugin.ElementLoop
import org.jetbrains.kotlin.formver.intrinsics.plugin.isPrimitiveArrayLoop
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.intrinsics.plugin.isCollectionLoop
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.isLibraryDeclaration
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.IterationSequenceSize
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name

private val textPackage = FqName("kotlin.text")
private val collectionsPackage = FqName("kotlin.collections")

/** A stdlib scope function or element loop whose last formal parameter is a callback. */
private enum class StdlibHof(val callableName: Name, val arity: Int, private val loop: ElementLoop? = null) {
    ForEach(ElementLoop.ForEach),
    ForEachIndexed(ElementLoop.ForEachIndexed),
    Count(ElementLoop.Count),
    Fold(ElementLoop.Fold),
    MapElements(ElementLoop.MapElements),
    MapNotNullElements(ElementLoop.MapNotNullElements),
    FilterElements(ElementLoop.FilterElements),
    FilterNotElements(ElementLoop.FilterNotElements),
    AnyMatch(ElementLoop.AnyMatch),
    AllMatch(ElementLoop.AllMatch),
    NoneMatch(ElementLoop.NoneMatch),
    IndexOfFirst(ElementLoop.IndexOfFirst),
    FirstOrNull(ElementLoop.FirstOrNull),
    Repeat(Name.identifier("repeat"), arity = 2),
    Let(Name.identifier("let"), arity = 1),
    Also(Name.identifier("also"), arity = 1),
    TakeIf(Name.identifier("takeIf"), arity = 1),
    TakeUnless(Name.identifier("takeUnless"), arity = 1),
    Apply(Name.identifier("apply"), arity = 1),
    Run(Name.identifier("run"), arity = 1),
    With(Name.identifier("with"), arity = 2),
    Context(Name.identifier("context"), arity = 2);

    val isScope: Boolean
        get() = this in Let..Context

    constructor(loop: ElementLoop) : this(loop.callableName, arity = loop.arity, loop = loop)

    val callableNames: List<Name>
        get() = loop?.callableNames ?: listOf(callableName)

    /** Whether the loop builds a List of its results. */
    val buildsList: Boolean
        get() = loop?.buildsList == true

    /** Whether the loop stops at the first index where the lambda's test holds. */
    val searches: Boolean
        get() = this in AnyMatch..FirstOrNull
}

private fun stdlibHofKind(symbol: FirCallableSymbol<*>, arity: Int, session: FirSession): StdlibHof? {
    val id = symbol.callableId ?: return null
    if (id.className != null) return null
    val hof = StdlibHof.entries.firstOrNull { id.callableName in it.callableNames && it.arity == arity } ?: return null
    val receiver = symbol.resolvedReceiverTypeRef?.coneType
    val function = symbol as? FirFunctionSymbol<*> ?: return null
    val lambdaArity = when (hof) {
        StdlibHof.ForEachIndexed, StdlibHof.Fold -> 2
        StdlibHof.Run -> if (receiver == null) 0 else 1
        else -> 1
    }
    if (function.valueParameterSymbols.last().resolvedReturnType.classId != ClassId.topLevel(FqName("kotlin.Function$lambdaArity"))) return null
    return when (id.packageName) {
        FqName("kotlin") -> hof.takeIf {
            when (it) {
                StdlibHof.Repeat, StdlibHof.With, StdlibHof.Context -> receiver == null
                StdlibHof.Run -> true
                else -> it.isScope && receiver != null
            }
        }
        collectionsPackage -> hof.takeIf { symbol.isCollectionLoop(session) || symbol.isPrimitiveArrayLoop(session) }
        textPackage -> hof.takeIf {
            it != StdlibHof.Fold && it != StdlibHof.Repeat && !it.isScope &&
                    !it.buildsList &&
                    receiver?.classId in listOf(ClassId.topLevel(FqName("kotlin.CharSequence")), ClassId.topLevel(FqName("kotlin.String")))
        }
        else -> null
    }
}

/** Whether the declared receiver of [this] is a `Map`, which selects entry-valued Map iteration. */
private fun FirFunctionCall.hasMapReceiver(): Boolean =
    toResolvedCallableSymbol()?.resolvedReceiverTypeRef?.coneType?.classId == ClassId.topLevel(FqName("kotlin.collections.Map"))

/** The lambda [call] passes to the loop template, if the receiver and callback are supported. */
private fun StmtConversionContext.templateLambda(call: FirFunctionCall): LambdaExp? {
    // The collection template reads the receiver's iteration observer, which needs it owned or immutable; any other
    // receiver is iterated by the opaque library call.
    if (call.isCollectionLoop(session) && call.extensionReceiver?.let { isImmutable(it) || ownsReceiverBefore(call, it) } != true) return null
    // Without the trusted collection view, as in a common source set the bundled specifications do not reach, the
    // call stays an opaque library call.
    if (call.isCollectionLoop(session) && !hasCollectionIterationModels(call.hasMapReceiver())) return null
    return lambdaArgument(call.arguments.last())
}

/** A lambda literal or an inline parameter bound to one; `null` otherwise. */
internal fun StmtConversionContext.lambdaArgument(argument: FirExpression): LambdaExp? =
    when (argument) {
        is FirAnonymousFunctionExpression -> convert(argument)
        is FirPropertyAccessExpression ->
            argument.calleeReference.toResolvedValueParameterSymbol()?.let(::resolveParameter)
        else -> null
    }?.let { it.ignoringMetaNodes() as? LambdaExp }?.also { executionAudit.consume(argument) }

private val builderFunctions = setOf(
    CallableId(textPackage, Name.identifier("buildString")),
    CallableId(collectionsPackage, Name.identifier("buildList")),
    CallableId(collectionsPackage, Name.identifier("buildSet")),
    CallableId(collectionsPackage, Name.identifier("buildMap")),
)

/**
 * Converts a call of `buildString`, `buildList`, `buildSet` or `buildMap` with a lambda and no capacity: the lambda
 * runs inlined on a builder known only by its type, and the result is known only by its type. `null` for any other
 * call.
 */
private fun StmtConversionContext.convertBuilderCall(call: FirFunctionCall): ExpEmbedding? {
    val symbol = call.toResolvedCallableSymbol() ?: return null
    if (!symbol.isLibraryDeclaration() || symbol.callableId !in builderFunctions || call.arguments.size != 1) return null
    val lambda = lambdaArgument(call.arguments.single()) ?: return null
    val builderType = lambda.function.receiverParameter?.typeRef?.coneType ?: return null
    val builder = declareAnonVar(embedType(builderType), unconstrainedValue(embedType(builderType)))
    executionAudit.evaluate(call.arguments.single())
    val invocation = withCallSite(call) { lambda.insertCall(listOf(builder.variable), this) }
    return blockOf(builder, invocation, unconstrainedValue(embedType(call)))
}

/**
 * The receiver a template iterates over, held in [variable]: its elements are [elementAt] each index below [length].
 * [factsReadable] says whether a pure expression over the elements may be stated in a loop invariant.
 */
internal data class TemplateReceiver(
    val variable: VariableEmbedding,
    val length: ExpEmbedding,
    val elementAt: (ExpEmbedding) -> ExpEmbedding,
    val factsReadable: Boolean,
    val snapshotInvariants: List<ExpEmbedding> = emptyList(),
    val owner: VariableEmbedding? = null,
)

/**
 * Converts a call to a stdlib inline higher-order function whose body is not available to a loop over the index that
 * calls the lambda argument inlined; `null` when [call] is not such a call.
 *
 * The loop head knows the index's bounds. Leading lambda invariants see the index, a fold accumulator, and an
 * optional iteration prefix; the element parameter is not in scope. A search (`any`, `all`, `none`, `indexOfFirst`,
 * `firstOrNull`) records the first index where its test holds and stops there; when the lambda's body is a single
 * pure expression, the loop keeps that the test holds at that
 * index and at no index before it.
 */
fun StmtConversionContext.convertStdlibHof(call: FirFunctionCall): ExpEmbedding? {
    convertBuilderCall(call)?.let { return it }
    val symbol = call.toResolvedCallableSymbol() as? FirFunctionSymbol<*> ?: return null
    val hof = stdlibHofKind(symbol, call.arguments.size, session) ?: return null
    if (hof.isScope) return convertScopeHof(call, symbol, hof)
    val lambda = templateLambda(call) ?: return null
    return when {
        hof.buildsList ->
            convertElementTemplate(call, hof, lambda, TemplateFamily.Builder)
        hof == StdlibHof.Fold || hof == StdlibHof.Count || hof.searches ->
            convertElementTemplate(call, hof, lambda, TemplateFamily.Reduction)
        else -> convertElementTemplate(call, hof, lambda, TemplateFamily.Visitor)
    }
}

private enum class TemplateFamily { Visitor, Builder, Reduction }

private fun StmtConversionContext.convertElementTemplate(
    call: FirFunctionCall,
    hof: StdlibHof,
    lambda: LambdaExp,
    family: TemplateFamily,
): ExpEmbedding {
    executionAudit.evaluate(call.arguments.last())
    val intType = buildType { int() }
    val prelude = mutableListOf<ExpEmbedding>()
    // The point whose state holds at the loop head. A lambda bound to an inline parameter is analysed with the function
    // that passes it and cannot name this body's variables, and the call moves nothing, so the state before the call
    // stands in for it.
    val head: FirElement = lambda.function.takeIf { ownershipFrame.analysis?.hasState(it) == true } ?: call
    val (receiver, accumulator) = if (hof == StdlibHof.Repeat) null to null else templateOperands(call, hof, lambda, head, prelude)
    val bound = receiver?.length ?: savedOperand(operandOf(call, call.arguments[0]), intType).also(prelude::add).variable
    val index = freshAnonVar(intType)
    prelude.add(Declare(index, IntLit(0)))
    val count = if (hof == StdlibHof.Count) freshAnonVar(intType) else null
    count?.let { prelude.add(Declare(it, IntLit(0))) }
    // The first index where the test holds, or -1.
    val found = if (hof.searches) freshAnonVar(intType) else null
    found?.let { prelude.add(Declare(it, IntLit(-1))) }

    val output = if (hof.buildsList) {
        freshAnonVar(buildType { iterationSequence() }).also {
            prelude.add(Declare(it, WithPosition(IterationSequenceOf(emptyList()), checkNotNull(call.source), specificationSnapshot = true)))
        }
    } else null
    val parameters = lambda.function.valueParameters.map { it.symbol }
    val accumulatorParameter = if (accumulator != null) parameters.first() else null
    val (indexParameter, elementParameter) = when (hof) {
        StdlibHof.ForEachIndexed -> parameters[0] to parameters[1]
        StdlibHof.Repeat -> parameters.single() to null
        StdlibHof.Fold -> null to parameters.last()
        else -> null to parameters.single()
    }
    val state = TemplateLoopState(index, count, found, accumulator, output)

    val inScope = ownershipFrame.scopeWith(retrievePropertiesAndParameters().toList())
    val typeInvariants =
        (inScope + listOfNotNull(receiver?.variable, receiver?.owner, index, count, found, accumulator, output)).flatMap { it.provenInvariants() }
    val invariants = templateInvariants(
        call, hof, lambda, receiver, bound,
        state,
        TemplateLambdaParameters(indexParameter, elementParameter, accumulatorParameter),
    )
    // A lambda analysed in place has the state before it join the entry and the back edge.
    val temporaryShapes = listOfNotNull(receiver?.owner?.let { org.jetbrains.kotlin.formver.core.linearization.OwnedShape(it, emptyList()) })
    val headShapes = ownedShapes({ it.stateBefore(head) }, inScope) + temporaryShapes
    val exitShapes = ownedShapes({ it.stateAfter(call) }, inScope) + temporaryShapes

    val loop = withFreshWhile(label = null) {
        val element = receiver?.elementAt(index)
        val args = listOfNotNull(accumulator, index.takeIf { indexParameter != null }, element)
        val ran: LambdasWithInvariants = linkedMapOf()
        val invocation = insideLoop(ran) {
            withCallSite(call) {
                if (elementParameter != null && call.hasMapReceiver()) withLibraryEntry(elementParameter) { lambda.insertCall(args, this) }
                else lambda.insertCall(args, this)
            }
        }
        val body = when (family) {
            TemplateFamily.Visitor -> invocation
            TemplateFamily.Builder -> builderIteration(call, hof, invocation, output!!, element!!)
            TemplateFamily.Reduction -> reductionIteration(hof, invocation, state)
        }
        val step = Assign(index, AddIntInt(index, IntLit(1)))
        val condition = LtIntInt(index, bound).let { if (found != null) And(it, LtIntInt(found, IntLit(0))) else it }
        loopOverUsedRoots(
            condition,
            blockOf(body, step),
            continueLabelName(),
            typeInvariants,
            invariants + callerInvariants(ran - lambda),
            headShapes,
            exitShapes,
        )
    }
    val result = when (hof) {
        StdlibHof.Count -> count!!
        StdlibHof.Fold -> accumulator!!
        StdlibHof.MapElements, StdlibHof.MapNotNullElements, StdlibHof.FilterElements, StdlibHof.FilterNotElements -> allocateCollectionList(call, output!!)
        StdlibHof.Repeat, StdlibHof.ForEach, StdlibHof.ForEachIndexed -> UnitLit
        else -> searchResult(call, hof, receiver!!, found!!)
    }
    return (prelude + loop + result).toBlock()
}

private fun StmtConversionContext.builderIteration(
    call: FirFunctionCall,
    hof: StdlibHof,
    invocation: ExpEmbedding,
    output: VariableEmbedding,
    element: ExpEmbedding,
): ExpEmbedding {
    // isCollectionLoop restricts builders to List results and admits Map entries only for map;
    // Map.filter is rejected during classification.
    val mapped = if (hof == StdlibHof.MapElements || hof == StdlibHof.MapNotNullElements) declareAnonVar(invocation.type, invocation) else null
    val value = mapped?.variable ?: element
    val append = WithPosition(
        Assign(output, OperatorExpEmbeddings.IterationSequenceAppend(output, IterationSequenceOf(listOf(value)))),
        checkNotNull(call.source), specificationSnapshot = true,
    )
    val unit = buildType { unit() }
    return when (hof) {
        StdlibHof.FilterElements -> If(invocation, append, UnitLit, unit)
        StdlibHof.FilterNotElements -> If(invocation, UnitLit, append, unit)
        StdlibHof.MapNotNullElements -> blockOf(mapped!!, If(NeCmp(value, NullLit), append, UnitLit, unit))
        else -> blockOf(mapped!!, append, UnitLit)
    }
}

private fun reductionIteration(hof: StdlibHof, invocation: ExpEmbedding, state: TemplateLoopState): ExpEmbedding {
    val unit = buildType { unit() }
    val (index, count, found, accumulator) = state
    return when {
        accumulator != null -> Assign(accumulator, invocation)
        count != null -> If(invocation, Assign(count, AddIntInt(count, IntLit(1))), UnitLit, unit)
        else -> {
            val test = if (hof == StdlibHof.AllMatch) Not(invocation) else invocation
            If(test, Assign(found!!, index), UnitLit, unit)
        }
    }
}

private data class TemplateLoopState(
    val index: VariableEmbedding,
    val count: VariableEmbedding?,
    val found: VariableEmbedding?,
    val accumulator: VariableEmbedding?,
    val output: VariableEmbedding?,
)

private data class TemplateLambdaParameters(
    val index: FirValueParameterSymbol?,
    val element: FirValueParameterSymbol?,
    val accumulator: FirValueParameterSymbol?,
)

private fun StmtConversionContext.templateInvariants(
    call: FirFunctionCall,
    hof: StdlibHof,
    lambda: LambdaExp,
    receiver: TemplateReceiver?,
    bound: ExpEmbedding,
    state: TemplateLoopState,
    parameters: TemplateLambdaParameters,
): List<ExpEmbedding> {
    val (index, count, found, accumulator, output) = state
    val (indexParameter, elementParameter, accumulatorParameter) = parameters
    return buildList {
        add(GeIntInt(index, IntLit(0)))
        // `repeat` with a negative count runs no iteration.
        add(if (receiver != null) LeIntInt(index, bound) else Or(LeIntInt(index, bound), EqCmp(index, IntLit(0))))
        receiver?.snapshotInvariants?.let(::addAll)
        count?.let { add(And(GeIntInt(it, IntLit(0)), LeIntInt(it, index))) }
        found?.let { add(And(GeIntInt(it, IntLit(-1)), LtIntInt(it, index))) }
        output?.let {
            val size = IterationSequenceSize(it)
            add(GeIntInt(size, IntLit(0)))
            add(if (hof == StdlibHof.MapElements) EqCmp(size, index) else LeIntInt(size, index))
            addAll(builderFacts(hof, lambda, elementParameter!!, receiver!!, index, it))
        }
        if (found != null && receiver?.factsReadable == true && elementParameter != null) {
            addAll(searchFacts(lambda, elementParameter, receiver, index, found, negate = hof == StdlibHof.AllMatch))
        }
        lambda.function.body?.statements?.firstOrNull()
            ?.let(::extractLoopInvariantsCall)?.let { specification ->
                val prefixParameter = specification.valueParameters.singleOrNull()?.symbol
                val prefix = prefixParameter?.let {
                    if (!call.isCollectionLoop(session)) {
                        throw UnsupportedFeatureException(specification.source, "an iteration prefix invariant on this receiver")
                    }
                    OperatorExpEmbeddings.IterationSequenceTake(receiver!!.variable, index)
                }
                addAll(
                    convertHoistedInvariants(
                        call, lambda, checkNotNull(specification.body), indexParameter, index, elementParameter,
                        listOfNotNull(
                            accumulatorParameter?.let { it to accumulator!! },
                            prefixParameter?.let { it to prefix!! },
                        ).toMap(),
                    )
                )
            }
    }
}

/** The shared trusted allocation boundary for collection builders. */
internal fun StmtConversionContext.allocateCollectionList(call: FirFunctionCall, sequence: ExpEmbedding): ExpEmbedding {
    val result = freshAnonVar(embedType(call))
    return CollectionListAllocation(result, WithPosition(
        EqCmp(collectionIterationSequence(result, call.source), sequence), checkNotNull(call.source), specificationSnapshot = true,
    ))
}

private fun StmtConversionContext.builderFacts(
    hof: StdlibHof,
    lambda: LambdaExp,
    parameter: FirValueParameterSymbol,
    receiver: TemplateReceiver,
    index: VariableEmbedding,
    output: VariableEmbedding,
): List<ExpEmbedding> {
    val j = freshAnonBuiltinVar(buildType { int() })
    val size = IterationSequenceSize(output)
    if (hof == StdlibHof.MapNotNullElements) {
        val value = IterationSequenceGet(output, j, buildType { nullableAny() })
        return listOf(ForAllEmbedding(j, listOf(Implies(And(GeIntInt(j, IntLit(0)), LtIntInt(j, size)), NeCmp(value, NullLit)))))
    }
    val source = receiver.elementAt(j).ignoringCastsAndMetaNodes()
    val mapped = pureLambdaValue(lambda.function, mapOf(parameter to source), lambda.oldState) ?: return emptyList()
    if (hof == StdlibHof.MapElements) {
        val value = IterationSequenceGet(output, j, mapped.type)
        val referenceType = buildType { nullableAny() }
        return listOf(ForAllEmbedding(j, listOf(Implies(
            And(And(GeIntInt(j, IntLit(0)), LtIntInt(j, index)), source.type.subTypeInvariant().fillHole(source)),
            EqCmp(value.withType(referenceType), mapped.withType(referenceType)),
        ))))
    }
    if (mapped.subtree().none { it == j }) {
        val kept = if (hof == StdlibHof.FilterNotElements) Not(mapped) else mapped
        return listOf(EqCmp(size, If(kept, index, IntLit(0), buildType { int() })))
    }
    val value = IterationSequenceGet(output, j, source.type, direct = true)
    val predicate = pureLambdaValue(lambda.function, mapOf(parameter to value), lambda.oldState) ?: return emptyList()
    return listOf(ForAllEmbedding(j, listOf(Implies(
        And(GeIntInt(j, IntLit(0)), LtIntInt(j, size)),
        if (hof == StdlibHof.FilterNotElements) Not(predicate) else predicate,
    ))))
}

private fun StmtConversionContext.convertScopeHof(
    call: FirFunctionCall,
    symbol: FirFunctionSymbol<*>,
    hof: StdlibHof,
): ExpEmbedding? {
    val arguments = call.parameterArguments(symbol)
    val callbackParameter = symbol.valueParameterSymbols.last()
    val (_, callbackArgument) = arguments.single { it.first == callbackParameter }
    val callback = callbackArgument.unwrapArgument()
    val explicitReceiver = hof == StdlibHof.With || hof == StdlibHof.Context
    val receiver = if (explicitReceiver) {
        val receiverParameter = symbol.valueParameterSymbols.first()
        val (_, receiverArgument) = arguments.single { it.first == receiverParameter }
        receiverArgument.unwrapArgument()
    } else call.extensionReceiver
    val callbackFirst = explicitReceiver && arguments.first().first == callbackParameter
    val evaluated = scopeCallback(call, hof, receiver, callback, callbackFirst) ?: return null
    val saved = receiver?.let { savedOperand(operandOf(call, it), embedType(it)) }
    val invocation = evaluated.invoke(listOfNotNull(saved?.variable))
    val declarations = if (callbackFirst) listOf(evaluated.declaration, saved) else listOf(saved, evaluated.declaration)
    return (declarations.filterNotNull() + scopeResult(call, hof, saved?.variable, invocation)).toBlock()
}

/** A callback of a scope function: [declaration], if present, evaluates it, and [invoke] calls it with the saved receiver. */
private data class ScopeCallback(val declaration: Declare?, val invoke: (List<ExpEmbedding>) -> ExpEmbedding)

/**
 * The [callback] of the scope function [call], or `null` when it is neither known nor a variable. A variable is saved when it
 * is [evaluatedFirst], before [receiver].
 */
private fun StmtConversionContext.scopeCallback(
    call: FirFunctionCall,
    hof: StdlibHof,
    receiver: FirExpression?,
    callback: FirExpression,
    evaluatedFirst: Boolean,
): ScopeCallback? {
    knownCallableReference(callback)?.let { resolveReference ->
        requireSharedReferenceInvocation(call, listOfNotNull(receiver))
        val reference = resolveReference()
        executionAudit.evaluate(callback)
        return ScopeCallback(reference.capture) { args ->
            invokeCallableReference(call, reference.captured(), listOfNotNull(receiver), args, scopeCallbackResult(call, hof))
        }
    }
    lambdaArgument(callback)?.let { lambda ->
        executionAudit.evaluate(callback)
        return ScopeCallback(null) { args -> withCallSite(call) { lambda.insertCall(args, this) } }
    }
    if (callback !is FirPropertyAccessExpression) return null
    val operand = operandOf(call, callback)
    val saved = if (evaluatedFirst) savedOperand(operand) else null
    val function = saved?.variable ?: evaluateNext(operand)
    val checkedInCaller = isInlinedParameterOfCheckedFunction(callback.calleeReference.toResolvedSymbol<FirBasedSymbol<*>>()?.let { localValue(it) })
    return ScopeCallback(saved) { args ->
        invokeFunctionValue(function, args, borrowed = emptySet(), scopeCallbackResult(call, hof), checkedInCaller = checkedInCaller)
    }
}

/**
 * Evaluates [operand] into a temporary of [type], also where it reads a variable, whose object the call may move. The
 * temporary holds no ownership unless the caller sets [Declare.targetOwned].
 */
private fun StmtConversionContext.savedOperand(operand: CallOperand, type: TypeEmbedding = operand.value.type): Declare =
    declareAnonVar(type, evaluateNext(operand)).copy(denotes = operand.expression?.let(::pathsDenotedBy))

private fun StmtConversionContext.scopeCallbackResult(call: FirFunctionCall, hof: StdlibHof) = when (hof) {
    StdlibHof.Also, StdlibHof.Apply -> UnitLit.type
    StdlibHof.TakeIf, StdlibHof.TakeUnless -> buildType { boolean() }
    else -> embedType(call)
}

/** The value of the scope function [hof], given its saved [receiver] and the [invocation] of its callback. */
private fun StmtConversionContext.scopeResult(
    call: FirFunctionCall,
    hof: StdlibHof,
    receiver: VariableEmbedding?,
    invocation: ExpEmbedding,
): ExpEmbedding = when (hof) {
    StdlibHof.Also, StdlibHof.Apply -> blockOf(invocation, receiver!!)
    StdlibHof.TakeIf, StdlibHof.TakeUnless -> {
        val type = embedType(call)
        val kept = receiver!!.withType(type)
        val absent = NullLit.withType(type)
        if (hof == StdlibHof.TakeIf) If(invocation, kept, absent, type) else If(invocation, absent, kept, type)
    }
    else -> invocation
}

/**
 * The receiver of [call], a template over a receiver, and the accumulator of a `fold`, declaring in [prelude] what they need.
 * The initial value of the accumulator runs after the receiver is evaluated and before its elements are read. Ownership of
 * the receiver is read at [head], the point whose state holds at the loop head.
 */
private fun StmtConversionContext.templateOperands(
    call: FirFunctionCall,
    hof: StdlibHof,
    lambda: LambdaExp,
    head: FirElement,
    prelude: MutableList<ExpEmbedding>,
): Pair<TemplateReceiver, VariableEmbedding?> {
    val receiverExp = call.extensionReceiver
        ?: throw SnaktInternalException(call.source, "A call to `${hof.callableName}` has no receiver.")
    val text = call.toResolvedCallableSymbol()?.callableId?.packageName == textPackage
    if (text && !receiverExp.resolvedType.isString) {
        throw UnsupportedFeatureException(call.source, "`${hof.callableName}` on a receiver that is not a `String`")
    }
    val collection = call.isCollectionLoop(session)
    if (collection) requireIntSizedIteration(receiverExp)
    val operand = operandOf(call, receiverExp)
    val initial = if (hof == StdlibHof.Fold) operandOf(call, call.arguments.first()) else null
    val held = if (collection) heldCollection(receiverExp, operand, listOfNotNull(initial))
    else heldIndexed(receiverExp, operand)
    held.declaration?.let(prelude::add)
    val accumulator = initial?.let { savedOperand(it, embedType(call)) }?.also(prelude::add)?.variable
    val receiver = if (collection) collectionReceiver(call, lambda, held, isImmutable(receiverExp), prelude)
    else indexedReceiver(receiverExp, held, head)
    return receiver to accumulator
}

internal fun StmtConversionContext.elementLoopReceiver(loop: ForRangeLoop, prelude: MutableList<ExpEmbedding>): TemplateReceiver {
    val receiver = checkNotNull(loop.iteratorCall.explicitReceiver)
    val held = heldIndexed(receiver, operandOf(loop.iteratorCall, receiver))
    held.declaration?.let(prelude::add)
    return indexedReceiver(receiver, held, loop.iteratorCall)
}

/** The receiver [value] of a loop, which [declaration] evaluates unless the loop reads it in place. */
private data class HeldReceiver(val value: ExpEmbedding, val declaration: Declare?) {
    fun variable(): VariableEmbedding = declaration?.variable ?: value.ignoringCastsAndMetaNodes() as VariableEmbedding
}

/**
 * Evaluates the collection [operand], which is owned unless it is immutable. An owned variable is read in place, through its
 * predicate, so none of [later] may assign it.
 */
private fun StmtConversionContext.heldCollection(
    receiver: FirExpression, operand: CallOperand, later: List<CallOperand>,
): HeldReceiver {
    if (isImmutable(receiver)) return savedOperand(operand, embedType(receiver)).let { HeldReceiver(it.variable, it) }
    if (operand.value.ignoringCastsAndMetaNodes() is VariableEmbedding) {
        return bindOperand(operand, later).let { HeldReceiver(it.stored, it.declaration) }
    }
    return savedOperand(operand, embedType(receiver)).copy(targetOwned = true).let { HeldReceiver(it.variable, it) }
}

/** Evaluates the string or array [operand]. An array `val` is read in place through its own predicate. */
private fun StmtConversionContext.heldIndexed(receiver: FirExpression, operand: CallOperand): HeldReceiver {
    if (receiver.resolvedType.isString) return savedOperand(operand, buildType { string() }).let { HeldReceiver(it.variable, it) }
    val isVal = (receiver.toResolvedCallableSymbol(session) as? FirVariableSymbol<*>)?.isVal == true
    if (isVal && operand.value.ignoringMetaNodes() is VariableEmbedding) {
        return HeldReceiver(evaluateNext(operand).ignoringMetaNodes(), declaration = null)
    }
    return savedOperand(operand, embedType(receiver)).let { HeldReceiver(it.variable, it) }
}

private fun StmtConversionContext.collectionReceiver(
    call: FirFunctionCall,
    lambda: LambdaExp,
    held: HeldReceiver,
    immutable: Boolean,
    prelude: MutableList<ExpEmbedding>,
): TemplateReceiver {
    val map = call.hasMapReceiver()
    fun snapshot(contents: () -> ExpEmbedding) = declareAnonVar(
        buildType { iterationSequence() },
        WithPosition(contents(), checkNotNull(call.source), specificationSnapshot = true),
    ).also(prelude::add).variable
    val elements = { collectionIterationSequence(held.value, call.source, map, immutable) }
    val entryValues = { mapValuesSequence(held.value, call.source, immutable) }
    val sequence = snapshot(elements)
    val values = if (map) snapshot(entryValues) else null
    val elementType = embedType(lambda.function.valueParameters.last().symbol.resolvedReturnType)
    prelude.add(assumeElementType(sequence, elementType))
    return TemplateReceiver(
        sequence,
        IterationSequenceSize(sequence),
        { IterationSequenceGet(sequence, it, elementType).withInvariants { proven = true } },
        factsReadable = true,
        snapshotInvariants = listOfNotNull(EqCmp(sequence, elements()), values?.let { EqCmp(it, entryValues()) }),
        owner = held.declaration?.takeIf { it.targetOwned == true }?.variable,
    )
}

private fun StmtConversionContext.indexedReceiver(receiver: FirExpression, held: HeldReceiver, head: FirElement): TemplateReceiver {
    if (receiver.resolvedType.isString) {
        return TemplateReceiver(held.variable(), StringLength(held.value), { StringGet(held.value, it) }, factsReadable = true)
    }
    val kind = PrimitiveArrayEmbedding.of(receiver.resolvedType.classId)
        ?: throw SnaktInternalException(receiver.source, "Element loop over unmodelled receiver ${receiver.resolvedType}.")
    val variable = held.variable()
    val owned = held.declaration == null && ownershipBefore(head, receiver) == Ownership.Owned
    return TemplateReceiver(
        variable, PrimitiveArraySize(variable), { PrimitiveArrayGet(kind, variable, it, owned) }, factsReadable = owned,
    )
}

/**
 * Assumes that every element of [sequence] has [elementType]. Kotlin's substituted element type supplies the same
 * typing assumption as an individual read.
 */
internal fun StmtConversionContext.assumeElementType(sequence: ExpEmbedding, elementType: TypeEmbedding): ExpEmbedding {
    val j = freshAnonBuiltinVar(buildType { int() })
    return InhaleDirect(ForAllEmbedding(j, listOf(Implies(
        And(GeIntInt(j, IntLit(0)), LtIntInt(j, IterationSequenceSize(sequence))),
        elementType.subTypeInvariant().fillHole(IterationSequenceGet(sequence, j, elementType, direct = true)),
    ))))
}

/** The value of the search [hof] over [receiver], given [found], the first index where its test holds or -1. */
private fun StmtConversionContext.searchResult(
    call: FirFunctionCall,
    hof: StdlibHof,
    receiver: TemplateReceiver,
    found: VariableEmbedding,
): ExpEmbedding = when (hof) {
    StdlibHof.AnyMatch -> GeIntInt(found, IntLit(0))
    StdlibHof.AllMatch, StdlibHof.NoneMatch -> LtIntInt(found, IntLit(0))
    StdlibHof.IndexOfFirst -> found
    StdlibHof.FirstOrNull -> {
        // stdlibHofKind excludes Map searches, so the witness has the result's element representation.
        val type = embedType(call)
        If(GeIntInt(found, IntLit(0)), receiver.elementAt(found).withType(type), NullLit.withType(type), type)
    }
    else -> throw SnaktInternalException(call.source, "`${hof.callableName}` is not a search.")
}

/**
 * The facts a search loop keeps when [lambda]'s body is a pure expression: its value (negated when [negate]) holds at [found]
 * when [found] is an index, and at no index below both [index] and [found].
 */
private fun StmtConversionContext.searchFacts(
    lambda: LambdaExp,
    elementParameter: FirValueParameterSymbol,
    receiver: TemplateReceiver,
    index: VariableEmbedding,
    found: VariableEmbedding,
    negate: Boolean,
): List<ExpEmbedding> {
    fun holdsAt(at: ExpEmbedding): ExpEmbedding? {
        val value = pureLambdaValue(lambda.function, mapOf(elementParameter to receiver.elementAt(at).ignoringCastsAndMetaNodes()), lambda.oldState) ?: return null
        return if (negate) Not(value) else value
    }
    val j = freshAnonBuiltinVar(buildType { int() })
    val atFound = holdsAt(found) ?: return emptyList()
    val atJ = holdsAt(j) ?: return emptyList()
    // A parameter-independent predicate has no quantified element term to trigger on.
    if (atJ.subtree().none { it == j }) {
        return listOf(
            Implies(GeIntInt(found, IntLit(0)), atFound),
            Implies(
                GeIntInt(index, IntLit(1)),
                EqCmp(found, If(atJ, IntLit(0), IntLit(-1), buildType { int() })),
            ),
        )
    }
    val searched =
        And(And(GeIntInt(j, IntLit(0)), LtIntInt(j, index)), Or(LtIntInt(found, IntLit(0)), LtIntInt(j, found)))
    return listOf(
        Implies(GeIntInt(found, IntLit(0)), atFound),
        ForAllEmbedding(j, listOf(Implies(searched, Not(atJ)))),
    )
}

/**
 * The invariants of [block], written at the start of [lambda], converted for the head of the loop that runs it for the
 * template [call]: [indexParameter] stands for [index], [additionalParameters] binds loop state, and [elementParameter]
 * may not be read.
 */
private fun StmtConversionContext.convertHoistedInvariants(
    call: FirFunctionCall,
    lambda: LambdaExp,
    block: FirBlock,
    indexParameter: FirValueParameterSymbol?,
    index: VariableEmbedding,
    elementParameter: FirValueParameterSymbol?,
    additionalParameters: Map<FirValueParameterSymbol, ExpEmbedding> = emptyMap(),
): List<ExpEmbedding> {
    val resolver = LoopHeadParameterResolver(
        InlineParameterResolver(
            substitutions = (additionalParameters + listOfNotNull(indexParameter).associateWith { index })
                .mapKeys { SubstitutedArgument.ValueParameter(it.key) },
            labelName = null,
            defaultResolvedReturnTarget = defaultResolvedReturnTarget,
        ),
        elementParameter,
    )
    return lambda.invariantsAtLoopHead(block, resolver, call, this)
}

private class LoopHeadParameterResolver(
    private val inner: ParameterResolver,
    private val elementParameter: FirValueParameterSymbol?,
) : ParameterResolver by inner {
    override fun tryResolveParameter(symbol: FirValueParameterSymbol): ExpEmbedding? {
        if (symbol == elementParameter) {
            throw UnsupportedFeatureException(
                symbol.source,
                "a loop invariant over the element; use `forEachIndexed` to state an invariant over the index",
            )
        }
        return inner.tryResolveParameter(symbol)
    }
}
