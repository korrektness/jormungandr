/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.expressions.FirCall
import org.jetbrains.kotlin.fir.expressions.FirDelegatedConstructorCall
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirSpreadArgumentExpression
import org.jetbrains.kotlin.fir.expressions.FirVarargArgumentsExpression
import org.jetbrains.kotlin.fir.expressions.FirVariableAssignment
import org.jetbrains.kotlin.fir.expressions.allReceiverExpressions
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.expressions.unwrapArgument
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.common.externalSpecificationSymbol
import org.jetbrains.kotlin.formver.intrinsics.plugin.ArrayBulk
import org.jetbrains.kotlin.formver.intrinsics.plugin.arrayBulk
import org.jetbrains.kotlin.formver.intrinsics.plugin.isCollectionLoop
import org.jetbrains.kotlin.formver.intrinsics.plugin.isGenericArrayElementAccess
import org.jetbrains.kotlin.formver.intrinsics.plugin.isGenericArraySet
import org.jetbrains.kotlin.formver.intrinsics.plugin.isIntrinsicArraySize
import org.jetbrains.kotlin.formver.intrinsics.plugin.isLoopAccumulator
import org.jetbrains.kotlin.formver.intrinsics.plugin.isPrimitiveArrayElementAccess
import org.jetbrains.kotlin.formver.intrinsics.plugin.isPrimitiveArrayLoop
import org.jetbrains.kotlin.formver.intrinsics.plugin.stringBuilderIntrinsic
import org.jetbrains.kotlin.formver.locality.plugin.CallArgumentLocalitiesMapper
import org.jetbrains.kotlin.formver.locality.plugin.Locality
import org.jetbrains.kotlin.formver.locality.plugin.QualifiedAccessArgumentLocalitiesMapper
import org.jetbrains.kotlin.formver.facts.implicitlyKeptOperands
import org.jetbrains.kotlin.formver.locality.plugin.lentReceivers
import org.jetbrains.kotlin.formver.locality.plugin.resolveLocality
import org.jetbrains.kotlin.formver.readonly.plugin.ReadOnlyContext
import org.jetbrains.kotlin.formver.readonly.plugin.isPure
import org.jetbrains.kotlin.formver.readonly.plugin.isPureCall

/** What a callee or a store may do with the object that an operand gives it. */
enum class OperandMode {
    /** The call forgets nothing about the object as an owned one, and does not reject another owner of it. */
    Read,

    /** The callee may write to the object and keep it. */
    MayKeep,

    /** The callee may write to the object, and does not keep it. */
    Lend,

    /** The callee takes ownership of the object. */
    Give,

    /** The callee owns the object until it returns. */
    LendOwned;

    /** Whether the callee owns the object, for a time or for good. */
    val takesOwnership: Boolean get() = this == Give || this == LendOwned

    /** Whether the caller does not have the object back after the call. */
    val givesUp: Boolean get() = this == Give || this == MayKeep

    /** Whether the caller has the operand back after the call. */
    val returnsOperand: Boolean get() = this == Lend || this == LendOwned
}

/** What a call does with one operand: its [mode], and the [paths] that the operand may denote, those of a shared `this` included. */
data class OperandTransfer(
    val mode: OperandMode,
    val paths: List<Path>,
    /** Whether the operand denotes nothing besides [paths], as a new object would be. */
    val denotesOnlyPaths: Boolean,
)

/**
 * What the flow analysis does with the operands of one call, property access or assignment. [handOver] is the state once every operand
 * is evaluated and before the call takes any.
 */
class CallTransfer(private val operands: Map<FirExpression, OperandTransfer>, val handOver: UniquenessState) {
    /** The transfer of [operand], or `null` when the call has no such operand. */
    operator fun get(operand: FirExpression): OperandTransfer? = operands[operand.unwrapArgument()]

    /** The operands that the call or the store may write, keep or own: those whose mode is not [OperandMode.Read]. */
    val taken: Collection<FirExpression> get() = operands.filterValues { it.mode != OperandMode.Read }.keys
}

/** The mode of each operand of one call, in the order in which the call takes them. */
internal typealias OperandModes = List<Pair<FirExpression, OperandMode>>

/** A call or store's modes and the value, if any, that stays in an owned path instead of escaping. */
internal data class OperandDecision(val modes: OperandModes, val stored: FirExpression? = null)

context(context: CheckerContext)
internal fun OperandModes.toTransfer(handOver: UniquenessState): CallTransfer = CallTransfer(
    flatMap { (operand, mode) -> operand.withElements(mode) }.associate { (expression, mode) ->
        expression to OperandTransfer(mode, expression.resolveDenotedState().enumeratePaths().toList(), expression.producesOnlyPaths())
    },
    handOver,
)

/** [this] operand and, for the arguments of a vararg parameter, each of them. The callee reads a spread array only to copy it. */
private fun FirExpression.withElements(mode: OperandMode): OperandModes {
    val elements = (this as? FirVarargArgumentsExpression)?.arguments.orEmpty()
    return listOf(unwrapArgument() to mode) +
            elements.map { it.unwrapArgument() to if (it is FirSpreadArgumentExpression) OperandMode.Read else mode }
}

/** The modes of the operands of [this] call, where [model] is the choice made for a receiver that an external model must own. */
context(context: CheckerContext)
internal fun FirFunctionCall.operandModes(readOnly: ReadOnlyContext, model: ModelAccessFact?): OperandModes {
    val operands = allReceiverExpressions + arguments
    if (this in readOnly) return operands.map { it to OperandMode.Read }
    val keeps = keptParameterOfReader() ?: return declaredModes(model)
    val kept = resolvedArgumentMapping?.entries?.singleOrNull { keeps(it.value.symbol) }?.key
    val owned = if (isPureCall(context.session)) declaredModes(model).filter { it.second.takesOwnership }.map { it.first } else emptyList()
    return operands.map {
        it to when (it) {
            kept -> OperandMode.MayKeep
            in owned -> OperandMode.LendOwned
            else -> OperandMode.Read
        }
    }
}

/**
 * For a call that only reads its operands, whatever their parameters declare, which parameter is the exception whose operand
 * it may keep. It is `null` for a call that treats its operands as their parameters declare.
 *
 * An element loop may return its initial accumulator, and `set` and `fill` store a value in the array. The other operations on
 * arrays and on a `StringBuilder` keep nothing. Neither does a `@Pure` call with a result that carries no object, unless a
 * call that it makes implicitly may; its callee still owns a `@Unique` argument until it returns.
 */
context(context: CheckerContext)
private fun FirFunctionCall.keptParameterOfReader(): ((FirValueParameterSymbol) -> Boolean)? {
    val session = context.session
    val bulk = arrayBulk(session)
    return when {
        isCollectionLoop(session) || isPrimitiveArrayLoop(session) -> { parameter -> parameter.isLoopAccumulator(session) }
        isGenericArraySet(session) -> { parameter -> parameter.name.asString() == "value" }
        bulk == ArrayBulk.Fill -> { parameter -> parameter.name.asString() == "element" }
        bulk != null || isGenericArrayElementAccess(session) || isPrimitiveArrayElementAccess(session) ||
                stringBuilderIntrinsic(session) != null -> { _ -> false }
        isPureCall(session) && !resolvedType.carriesObject() && implicitlyKeptOperands().isEmpty() -> { _ -> false }
        else -> null
    }
}

/** The modes that the parameters of the callee declare. */
context(context: CheckerContext)
private fun FirFunctionCall.declaredModes(model: ModelAccessFact?): OperandModes {
    val callee = toResolvedCallableSymbol()
    val gated = callee?.let { receiverRequiringModelOwnership(it) }
    val checked = model?.checked == true
    val lent = localOperands(CallArgumentLocalitiesMapper.mapArgumentTypeFactsOf(this)).toMutableSet()
    if (gated != null && gated === extensionReceiver) {
        val modelBorrows = callee.externalSpecificationSymbol(context.session).receiverParameterSymbol?.resolveLocality() == Locality.Local
        if (checked && modelBorrows) lent += gated else lent -= gated
    }
    val owned = if (gated != null && !checked) emptySet() else ownedOperands(CallArgumentUniquenessesMapper.mapArgumentTypeFactsOf(this)) +
            listOfNotNull(gated)
    val taken = lentReceivers(context.session) + arguments
    return allReceiverExpressions.filter { it !in taken }.map { it to OperandMode.Read } +
            taken.map { it to operandMode(owned = it in owned, lent = it in lent) }
}

/**
 * The modes of the arguments of [this] call of a superclass constructor or of another constructor of the same class, as the
 * parameters of the callee declare them.
 */
context(context: CheckerContext)
internal fun FirDelegatedConstructorCall.operandModes(readOnly: ReadOnlyContext): OperandModes {
    if (this in readOnly) return arguments.map { it to OperandMode.Read }
    val lent = CallArgumentLocalitiesMapper.mapArgumentTypeFactsOf(this)
        .filter { (_, locality) -> locality == Locality.Local }.mapTo(mutableSetOf()) { it.first }
    val owned = CallArgumentUniquenessesMapper.mapArgumentTypeFactsOf(this)
        .filter { (_, uniqueness) -> uniqueness == Uniqueness.Unique }.mapTo(mutableSetOf()) { it.first }
    return arguments.map { it to operandMode(owned = it in owned, lent = it in lent) }
}

/** The modes of the receivers of [this] property access, which takes them only where it calls an accessor. */
context(context: CheckerContext)
internal fun FirQualifiedAccessExpression.accessorModes(
    readOnly: ReadOnlyContext,
    model: ModelAccessFact?,
    property: FirPropertySymbol? = accessorCallProperty(context.session),
): OperandModes {
    val session = context.session
    val takesReceivers = this !in readOnly && stringBuilderIntrinsic(session) == null && property != null &&
            !property.isIntrinsicArraySize(session) && !(property.isPure(session) && !resolvedType.carriesObject())
    if (!takesReceivers) return allReceiverExpressions.map { it to OperandMode.Read }
    val lent = localOperands(emptyList())
    val gated = toResolvedCallableSymbol()?.let { receiverRequiringModelOwnership(it) }
    val owned = if (gated != null && model?.checked != true) emptySet() else ownedOperands(emptyList()) + listOfNotNull(gated)
    return allReceiverExpressions.map { it to operandMode(owned = it in owned, lent = it in lent) }
}

/** The uniqueness a write requires, independently of whether the caller keeps the object as owned after the write. */
internal data class StoreTarget(
    val inferred: FirBasedSymbol<*>?,
    val required: Uniqueness,
    val setter: FirPropertySymbol?,
    val takesOwnership: Boolean,
)

context(context: CheckerContext)
internal fun FirExpression.storeTarget(): StoreTarget {
    val setter = (this as? FirQualifiedAccessExpression)?.accessorCallProperty(context.session)
    if (setter != null) {
        val required = setter.resolveUniqueness()
        return StoreTarget(null, required, setter, required == Uniqueness.Unique)
    }
    val inferred = wholeInferredLocal()
    if (inferred != null) return StoreTarget(inferred, Uniqueness.Shared, null, takesOwnership = false)
    val declared = resolveUniqueness()
    val required = if (storesOnlyUnique(context.session)) Uniqueness.Unique else declared
    return StoreTarget(null, required, null, declared == Uniqueness.Unique)
}

/** A store takes the value before the receivers. A required unique value cannot be shared even for an unowned slot. */
internal data class StoreModes(
    val target: StoreTarget,
    private val value: FirExpression,
    private val mode: OperandMode,
    val receivers: OperandModes,
) {
    val decision: OperandDecision get() = OperandDecision(
        listOf(value to mode) + receivers,
        value.takeIf { mode == OperandMode.Give && target.setter == null }?.unwrapArgument(),
    )
    val sharesSource: Boolean get() = mode == OperandMode.MayKeep && target.required == Uniqueness.Shared
}

context(context: CheckerContext)
internal fun FirVariableAssignment.storeModes(readOnly: ReadOnlyContext, before: UniquenessFlowFacts, source: AccessState): StoreModes {
    val access = assignedExpression as? FirQualifiedAccessExpression
    val target = assignedExpression.storeTarget()
    val owns = access != null && target.takesOwnership && (target.setter != null || !before.hasLostOwner(access))
    val model = if (access != null && target.setter != null) {
        before.copy(paths = source.move(before.paths)).classify(access)
    } else null
    val receivers = access?.accessorModes(readOnly, model, target.setter).orEmpty()
    return StoreModes(target, rValue, operandMode(owned = owns, lent = false), receivers)
}

/** The modes of the operands of [this] `==`, `!=` or string template, whose implicit calls may keep some of them. */
context(context: CheckerContext)
fun FirCall.implicitOperandModes(readOnly: Boolean): List<Pair<FirExpression, OperandMode>> {
    val kept = if (readOnly) emptyList() else implicitlyKeptOperands()
    return arguments.map { it to if (it in kept) OperandMode.MayKeep else OperandMode.Read }
}

/** The mode of an operand that a parameter takes according to its ownership and borrowing annotations. */
fun operandMode(owned: Boolean, lent: Boolean): OperandMode = when {
    owned -> if (lent) OperandMode.LendOwned else OperandMode.Give
    lent -> OperandMode.Lend
    else -> OperandMode.MayKeep
}

/** The receivers of [this] access, and the [arguments] with their localities, that the callee borrows. */
context(context: CheckerContext)
private fun FirQualifiedAccessExpression.localOperands(arguments: List<Pair<FirExpression, Locality>>): Set<FirExpression> =
    (QualifiedAccessArgumentLocalitiesMapper.mapArgumentTypeFactsOf(this) + arguments)
        .filter { (_, locality) -> locality == Locality.Local }.mapTo(mutableSetOf()) { it.first }

/**
 * The receivers of [this] access, and the [arguments] with their uniqueness, that the callee owns. It owns the object under
 * construction too when it is lent to such a member, although that object is no path of the caller.
 */
context(context: CheckerContext)
private fun FirQualifiedAccessExpression.ownedOperands(arguments: List<Pair<FirExpression, Uniqueness>>): Set<FirExpression> {
    val owned = (QualifiedAccessArgumentUniquenessMapper.mapArgumentTypeFactsOf(this) + arguments)
        .filter { (_, uniqueness) -> uniqueness == Uniqueness.Unique }.mapTo(mutableSetOf()) { it.first }
    val constructed = dispatchReceiver ?: return owned
    val callee = toResolvedCallableSymbol() ?: return owned
    if (callee.resolveDispatchReceiverUniqueness() == Uniqueness.Unique && constructed.isLendableConstructionReceiver(callee, this)) {
        owned += constructed
    }
    return owned
}
