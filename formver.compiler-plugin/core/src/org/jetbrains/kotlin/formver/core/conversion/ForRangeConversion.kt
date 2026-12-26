/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.common.hasUserModel
import org.jetbrains.kotlin.formver.common.isLibraryDeclaration
import org.jetbrains.kotlin.formver.intrinsics.plugin.byteArrayClassId
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.expressions.FirBlock
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirLiteralExpression
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirStatement
import org.jetbrains.kotlin.fir.expressions.FirWhileLoop
import org.jetbrains.kotlin.fir.expressions.argument
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.types.isArrayType
import org.jetbrains.kotlin.fir.types.isInt
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.fir.types.isPrimitiveArray
import org.jetbrains.kotlin.fir.types.isString
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.core.embeddings.LabelEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.LabelLink
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.properties.ClassPropertyAccess
import org.jetbrains.kotlin.formver.core.embeddings.properties.GenericArraySizeProperty
import org.jetbrains.kotlin.formver.core.embeddings.properties.PrimitiveArraySizeProperty
import org.jetbrains.kotlin.formver.core.embeddings.properties.SpecialProperty
import org.jetbrains.kotlin.formver.core.embeddings.properties.StringSizeProperty
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.AddIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.And
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.GeIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.GtIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.LeIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.LtIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.Not
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.Or
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.SubIntInt
import org.jetbrains.kotlin.formver.intrinsics.plugin.primitiveArrayClassIds
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.SpecialNames

private val rangesPackage = FqName("kotlin.ranges")
private val intClassId = ClassId.topLevel(FqName("kotlin.Int"))

private val untilId = CallableId(rangesPackage, Name.identifier("until"))
private val downToId = CallableId(rangesPackage, Name.identifier("downTo"))
private val stepId = CallableId(rangesPackage, Name.identifier("step"))
private val rangeToId = CallableId(intClassId, Name.identifier("rangeTo"))
private val rangeUntilId = CallableId(intClassId, Name.identifier("rangeUntil"))

private val textIndicesId = CallableId(FqName("kotlin.text"), Name.identifier("indices"))
private val collectionsIndicesId = CallableId(FqName("kotlin.collections"), Name.identifier("indices"))

enum class IntProgressionKind { Until, RangeTo, DownTo }

/** A bound of an [IntProgressionCall]. */
sealed interface ProgressionBound {
    data class Written(val expression: FirExpression) : ProgressionBound
    data object Zero : ProgressionBound
    /** The length of a String or the size of an array [receiver], read through [property]. */
    data class SizeOf(val receiver: FirExpression, val property: SpecialProperty) : ProgressionBound
}

/**
 * An `Int` progression written as `first until bound`, `first ..< bound`, `first .. bound` or `first downTo bound`,
 * or as `indices` of a String or a modelled array, which is `0 until` its length or size.
 */
data class IntProgressionCall(
    val first: ProgressionBound,
    val bound: ProgressionBound,
    val kind: IntProgressionKind,
    val step: FirExpression?,
)

/**
 * A `for` loop over [progression], or over the elements of a String or ByteArray when it is null.
 * FIR desugars it to an `<iterator>` property and a while loop whose body
 * declares [variable] from the iterator and then runs [body]. No callable that the desugared loop calls has a user's
 * external model.
 */
data class ForRangeLoop(
    val loop: FirWhileLoop,
    val variable: FirProperty,
    val body: List<FirStatement>,
    val progression: IntProgressionCall?,
    val iteratorCall: FirFunctionCall,
)

fun FirBlock.asForRangeLoop(session: FirSession): ForRangeLoop? {
    val iterator = statements.getOrNull(0) as? FirProperty ?: return null
    if (iterator.name != SpecialNames.ITERATOR || statements.size != 2) return null
    val loop = statements[1] as? FirWhileLoop ?: return null
    val iteratorCall = iterator.initializer as? FirFunctionCall ?: return null
    val receiver = iteratorCall.explicitReceiver ?: return null
    val progression = receiver.intProgressionCall(session)
    if (progression == null && !iteratorCall.isIndexedIterator(receiver)) return null
    val variable = loop.block.statements.firstOrNull() as? FirProperty ?: return null
    val rest = loop.block.statements.drop(1)
    val body = (rest.singleOrNull() as? FirBlock)?.statements ?: rest
    val replacedCalls = listOf(iteratorCall, loop.condition, variable.initializer)
    return ForRangeLoop(loop, variable, body, progression, iteratorCall).takeUnless {
        replacedCalls.any { (it as? FirFunctionCall)?.toResolvedCallableSymbol()?.hasUserModel(session) == true }
    }
}

private fun FirFunctionCall.isIndexedIterator(receiver: FirExpression): Boolean {
    val symbol = toResolvedCallableSymbol() ?: return false
    if (!symbol.isLibraryDeclaration()) return false
    val iterator = Name.identifier("iterator")
    return when (symbol.callableId) {
        CallableId(FqName("kotlin.text"), iterator) -> receiver.resolvedType.isString
        CallableId(byteArrayClassId, iterator) -> receiver.resolvedType.classId == byteArrayClassId
        else -> false
    }
}

private fun FirExpression.intProgressionCall(session: FirSession): IntProgressionCall? {
    if ((this as? FirQualifiedAccessExpression)?.toResolvedCallableSymbol()?.hasUserModel(session) == true) return null
    indicesProgression()?.let { return it }
    val call = this as? FirFunctionCall ?: return null
    val receiver = call.explicitReceiver
    if (receiver == null || call.argumentList.arguments.size != 1 || !call.argument.resolvedType.isInt) return null
    val callableId = call.toResolvedCallableSymbol()?.callableId
    if (callableId == stepId) {
        return receiver.intProgressionCall(session)?.takeIf { it.step == null }?.copy(step = call.argument)
    }
    val kind = when (callableId) {
        untilId, rangeUntilId -> IntProgressionKind.Until
        rangeToId -> IntProgressionKind.RangeTo
        downToId -> IntProgressionKind.DownTo
        else -> null
    }
    if (kind == null || !receiver.resolvedType.isInt) return null
    return IntProgressionCall(ProgressionBound.Written(receiver), ProgressionBound.Written(call.argument), kind, null)
}

private fun FirExpression.indicesProgression(): IntProgressionCall? {
    val access = this as? FirPropertyAccessExpression ?: return null
    val callableId = access.toResolvedCallableSymbol()?.callableId
    if (callableId != textIndicesId && callableId != collectionsIndicesId) return null
    val receiver = access.extensionReceiver ?: return null
    val type = receiver.resolvedType
    val property = when {
        type.isString -> StringSizeProperty
        type.classId in primitiveArrayClassIds -> PrimitiveArraySizeProperty
        type.isArrayType && !type.isPrimitiveArray -> GenericArraySizeProperty
        else -> return null
    }
    return IntProgressionCall(ProgressionBound.Zero, ProgressionBound.SizeOf(receiver, property), IntProgressionKind.Until, null)
}

/**
 * Converts [forLoop] to a loop over an index for element iteration or over the loop variable for a progression.
 * The counter is declared before the loop and stepped after the body, at
 * the label that `continue` reaches. The loop head knows the counter's bounds. On a progression the user's invariants
 * see its value for the coming iteration, or the value it stops at once the loop exits.
 */
fun StmtConversionContext.convertForRangeLoop(forLoop: ForRangeLoop): ExpEmbedding = withNewScope {
    fun accountReceiver(call: FirExpression): FirExpression {
        val receiver = checkNotNull((call as FirFunctionCall).explicitReceiver)
        executionAudit.consume(call)
        executionAudit.consume(receiver)
        executionAudit.evaluate(receiver)
        return receiver
    }
    executionAudit.consume(forLoop.loop)
    accountReceiver(forLoop.loop.condition)
    accountReceiver(checkNotNull(forLoop.variable.initializer))
    val progression = forLoop.progression ?: return@withNewScope convertElementLoop(forLoop)
    val range = accountReceiver(forLoop.iteratorCall)
    val boundsAccess = if (progression.step == null) range else accountReceiver(range)
    val prelude = mutableListOf<ExpEmbedding>()
    // The bounds and the step are evaluated once, before the loop.
    fun stored(value: ExpEmbedding): ExpEmbedding {
        val declaration = declareAnonVar(buildType { int() }, value)
        prelude.add(declaration)
        return declaration.variable
    }
    fun operandValue(access: FirExpression, exp: FirExpression): ExpEmbedding = evaluateNext(operandOf(access, exp))
    fun evaluatedOnce(access: FirExpression, exp: FirExpression): ExpEmbedding =
        operandValue(access, exp).let { if (exp is FirLiteralExpression) it else stored(it) }
    fun boundValue(bound: ProgressionBound): ExpEmbedding = when (bound) {
        is ProgressionBound.Written -> evaluatedOnce(boundsAccess, bound.expression)
        ProgressionBound.Zero -> IntLit(0)
        is ProgressionBound.SizeOf -> stored(
            ClassPropertyAccess(operandValue(boundsAccess, bound.receiver), bound.property.property, buildType { int() }).getValue(this)
        )
    }

    val first = boundValue(progression.first)
    val bound = boundValue(progression.bound)
    val step = progression.step?.let { evaluatedOnce(range, it) }
    // `step` throws on a step that is not positive.
    val positiveLiteralStep = ((progression.step as? FirLiteralExpression)?.value as? Long)?.let { it > 0 } == true
    if (step != null && !positiveLiteralStep) {
        prelude.add(If(Not(GtIntInt(step, IntLit(0))), exceptionalExit(KotlinCondition.ExceptionSource.THROW, throwEffect), UnitLit, buildType { unit() }))
    }
    val declaration = declareLocalProperty(forLoop.variable.symbol, first)
    val variable = declaration.variable
    val stepAmount = step ?: IntLit(1)

    val descending = progression.kind == IntProgressionKind.DownTo
    val condition = when (progression.kind) {
        IntProgressionKind.Until -> LtIntInt(variable, bound)
        IntProgressionKind.RangeTo -> LeIntInt(variable, bound)
        IntProgressionKind.DownTo -> GeIntInt(variable, bound)
    }
    // Whether one step from [value] leaves `Int`.
    fun stepLeavesInt(value: ExpEmbedding) =
        if (descending) LtIntInt(value, AddIntInt(IntLit(Int.MIN_VALUE), stepAmount))
        else GtIntInt(value, SubIntInt(IntLit(Int.MAX_VALUE), stepAmount))
    // How far the last step may take the variable past the bound; any `Int` is in reach when a step from the bound
    // leaves `Int`.
    val reach = when (progression.kind) {
        IntProgressionKind.Until ->
            if (step == null) LeIntInt(variable, bound)
            else Or(stepLeavesInt(bound), LtIntInt(variable, AddIntInt(bound, stepAmount)))
        IntProgressionKind.RangeTo -> Or(stepLeavesInt(bound), LeIntInt(variable, AddIntInt(bound, stepAmount)))
        IntProgressionKind.DownTo -> Or(stepLeavesInt(bound), GeIntInt(variable, SubIntInt(bound, stepAmount)))
    }
    val started = if (descending) LeIntInt(variable, first) else LeIntInt(first, variable)
    // A loop that runs no iteration leaves the variable at `first`, which may lie beyond the bound.
    val bounds = And(started, Or(reach, EqCmp(variable, first)))
    // An element from which a step leaves `Int` is the last, and the loop leaves after it without stepping. The
    // invariants are not asserted after that exit, since the value one step past is no `Int`.
    val lastElement = stepLeavesInt(variable)
    val stepped = Assign(variable, if (descending) SubIntInt(variable, stepAmount) else AddIntInt(variable, stepAmount))
    val exitGuard = Not(And(condition, lastElement))

    val loop = convertLoop(
        forLoop.loop, { condition }, extractLoopInvariants(forLoop.body), listOf(bounds), { loopHeadLabelName() }, exitGuard,
    ) {
        val body = convertStatements(forLoop.body)
        val advance = If(lastElement, Goto(LabelLink(breakLabelName())), stepped, buildType { unit() })
        blockOf(body, LabelExp(LabelEmbedding(continueLabelName())), advance)
    }
    (prelude + declaration + loop).toBlock()
}
