/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.declarations.FirAnonymousFunction
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirReturnExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirSmartCastExpression
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.scopes.getDeclaredConstructors
import org.jetbrains.kotlin.fir.scopes.impl.declaredMemberScope
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.embeddings.callables.insertCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.linearization.OwnedShape
import org.jetbrains.kotlin.formver.core.purity.isPure
import org.jetbrains.kotlin.formver.locality.plugin.receiverTemporaryInitializer
import org.jetbrains.kotlin.formver.intrinsics.plugin.isPrimitiveArrayGet

/**
 * Converts a call to `get` or `set` of a modelled primitive array, in any syntactic form, to the intrinsic element
 * access.
 */
fun StmtConversionContext.convertPrimitiveArrayElementAccess(call: FirFunctionCall): ExpEmbedding {
    val receiver = call.dispatchReceiver
        ?: throw SnaktInternalException(call.source, "A primitive array element access has no receiver.")
    val callableId = call.toResolvedCallableSymbol()?.callableId
    val kind = PrimitiveArrayEmbedding.of(callableId?.classId)
        ?: throw SnaktInternalException(call.source, "Element access of unmodelled class ${callableId?.classId}.")
    val isGet = callableId?.isPrimitiveArrayGet() == true
    val owned = ownershipBefore(call, receiver) == Ownership.Owned
    val symbol = receiver.arraySymbol()
    if (isGet) {
        return convertArrayRead(call, receiver) { array, index -> PrimitiveArrayGet(kind, array, index, owned, symbol, isHeld(receiver)) }
    }
    recordSharedElementWrite(call, receiver, kind, owned)
    val operands = convertArrayStoreOperands(call, receiver)
    return operands.wrap(elementWrite(call, operands, receiver, kind, owned))
}

/**
 * The modelled primitive array class whose `(size, init)` constructor [this] call is, or `null`.
 */
private fun FirFunctionCall.primitiveArrayInitKind(): PrimitiveArrayEmbedding? {
    val symbol = calleeReference.symbol as? FirConstructorSymbol ?: return null
    return PrimitiveArrayEmbedding.of(symbol.callableId.classId).takeIf { symbol.valueParameterSymbols.size == 2 }
}

/**
 * Whether [this] call is the `(size, init)` constructor of a modelled primitive array, such as `IntArray(size, init)`.
 */
fun FirFunctionCall.isPrimitiveArrayInit(): Boolean = primitiveArrayInitKind() != null

private fun StmtConversionContext.primitiveArrayInitOperands(
    call: FirFunctionCall,
    kind: PrimitiveArrayEmbedding,
): Pair<ExpEmbedding, LambdaExp> {
    val mapping = call.resolvedArgumentMapping
        ?: throw SnaktInternalException(call.source, "No resolved arguments for ${kind.classId} constructor.")
    var sizeOperand: ExpEmbedding? = null
    var initializer: LambdaExp? = null
    for ((argument, parameter) in mapping) {
        when (parameter.name.asString()) {
            "size" -> sizeOperand = evaluateOperands(listOf(operandOf(call, argument))).values.single()
            "init" -> {
                initializer = convert(argument).ignoringMetaNodes() as? LambdaExp
                    ?: throw UnsupportedFeatureException(argument.source, "a primitive array initializer that is not a lambda")
                executionAudit.evaluate(argument)
            }
        }
    }
    val size = sizeOperand ?: throw SnaktInternalException(call.source, "Missing size operand for ${kind.classId} constructor.")
    val init = initializer ?: throw SnaktInternalException(call.source, "Missing init operand for ${kind.classId} constructor.")
    return size to init
}

/**
 * Converts `C(size, init)`, for a modelled primitive array class `C`, to `C(size)` followed by a loop that writes
 * `init(i)` to each element `i`, with `init` inlined. When the body of `init` is a pure expression, the loop keeps the fact that each element written
 * so far equals that expression at its index, so the fact holds of every element after the loop.
 */
fun StmtConversionContext.convertPrimitiveArrayInit(call: FirFunctionCall): ExpEmbedding {
    val kind = call.primitiveArrayInitKind()
        ?: throw SnaktInternalException(call.source, "Not a primitive array initializing constructor.")
    val (sizeValue, init) = primitiveArrayInitOperands(call, kind)
    val arrayClass = session.symbolProvider.getClassLikeSymbolByClassId(kind.classId) as FirClassSymbol<*>
    val sizedConstructor = arrayClass.declaredMemberScope(session, memberRequiredPhase = null).getDeclaredConstructors()
        .single { it.valueParameterSymbols.size == 1 }
    val intType = buildType { int() }
    val size = freshAnonVar(intType)
    val array = freshAnonVar(embedType(call))
    val index = freshAnonVar(intType)

    val fill = withFreshWhile(label = null) {
        val inScope = retrievePropertiesAndParameters().toList()
        val typeInvariants = (inScope + index).flatMap { it.provenInvariants() }
        val invariants = buildList {
            add(OperatorExpEmbeddings.GeIntInt(index, IntLit(0)))
            add(OperatorExpEmbeddings.LeIntInt(index, size))
            add(EqCmp(PrimitiveArraySize(array), size))
            initValueAt(init)?.let { (j, value) ->
                val written = OperatorExpEmbeddings.And(
                    OperatorExpEmbeddings.GeIntInt(j, IntLit(0)),
                    OperatorExpEmbeddings.LtIntInt(j, index),
                )
                add(ForAllEmbedding(j, listOf(OperatorExpEmbeddings.Implies(written, EqCmp(PrimitiveArrayGet(kind, array, j, receiverOwned = true), value)))))
            }
        }
        val shapes = ownedShapes({ it.stateBefore(call) }, inScope) + OwnedShape(array, emptyList())
        val ran: LambdasWithInvariants = linkedMapOf()
        val value = insideLoop(ran) { withCallSite(call) { init.insertCall(listOf(index), this) } }
        val write = writeElement(
            array, index, value,
            InvocationTarget.ElementWrite(kind, receiverOwned = true, sourceValue = value, pointwise = writesArraysPointwise),
            exit = null,
        )
        val step = Assign(index, OperatorExpEmbeddings.AddIntInt(index, IntLit(1)))
        loopOverUsedRoots(
            OperatorExpEmbeddings.LtIntInt(index, size),
            blockOf(write, step),
            continueLabelName(),
            typeInvariants,
            invariants + callerInvariants(ran),
            shapes,
            shapes,
        )
    }
    val construct = withCallSite(call) { embedAnyFunction(sizedConstructor).insertCall(listOf(size), this, array.type) }
    return PrimitiveArrayInit(
        array,
        blockOf(
            Declare(size, sizeValue),
            Declare(array, construct, targetOwned = true),
            Declare(index, IntLit(0)),
            fill,
        ),
    )
}

/**
 * The value of [init] at a fresh quantified index, with that index, when the body of [init] is a single pure
 * expression; `null` otherwise.
 */
private fun StmtConversionContext.initValueAt(init: LambdaExp): Pair<VariableEmbedding, ExpEmbedding>? {
    val parameter = init.function.valueParameters.single().symbol
    val j = freshAnonBuiltinVar(embedType(parameter.resolvedReturnType))
    return pureLambdaValue(init.function, mapOf(parameter to j), init.oldState)?.let { j to it }
}

/**
 * The body of [lambda] converted with each of its parameters replaced by the expression [arguments] maps it to, when
 * the body is a single expression and that conversion is pure; `null` otherwise. A `==` that executes an arbitrary
 * `equals` while the specification compares through [EqualsRelation] gives `null`: the value would not describe the
 * lambda's results.
 */
fun StmtConversionContext.pureLambdaValue(
    lambda: FirAnonymousFunction,
    arguments: Map<FirValueParameterSymbol, ExpEmbedding>,
    lambdaOldState: OldState = oldState,
): ExpEmbedding? {
    val statement = lambda.body?.statements?.singleOrNull() ?: return null
    val result = when (statement) {
        is FirReturnExpression -> statement.result.takeIf { statement.target.labeledElement == lambda }
        is FirExpression -> statement
        else -> null
    } ?: return null
    val methodCtxFactory = MethodContextFactory(
        signature,
        InlineParameterResolver(
            substitutions = arguments.mapKeys { SubstitutedArgument.ValueParameter(it.key) },
            labelName = null,
            defaultResolvedReturnTarget = defaultResolvedReturnTarget,
        ),
        ownershipFrame = ownershipFrame,
        parent = this,
    )
    val value = withNoScope { withMethodCtx(methodCtxFactory) { withOldState(lambdaOldState) { convert(result) } } }
    // Observer reads may carry inferred result typing; a pure relation needs only the read itself.
    var relation = value.ignoringMetaNodes()
    while (relation is InhaleInvariants) relation = relation.exp.ignoringMetaNodes()
    return relation.takeIf { it.isPure() && !it.comparesExecutedEqualsByRelation() }
}

private fun ExpEmbedding.comparesExecutedEqualsByRelation(): Boolean = subtree().any { node ->
    node is ObjectEquality && node.specified.subtree().any { it is EqualsRelation } &&
            node.executed?.subtree()?.none { it is EqualsRelation } != false
}

/** The variable or property that [this] array expression reads, for naming it in a bounds error. */
internal fun FirExpression.arraySymbol(): FirBasedSymbol<*>? = when (this) {
    is FirSmartCastExpression -> originalExpression.arraySymbol()
    is FirQualifiedAccessExpression -> when (val symbol = calleeReference.symbol) {
        is FirVariableSymbol<*> -> symbol.receiverTemporaryInitializer?.arraySymbol() ?: symbol
        else -> null
    }
    else -> null
}
