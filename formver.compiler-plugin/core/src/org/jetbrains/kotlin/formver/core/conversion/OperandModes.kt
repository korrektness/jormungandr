/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.core.embeddings.expression.OperandUse
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.render
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.core.boundDispatchReceiver
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineCallable
import org.jetbrains.kotlin.formver.core.embeddings.expression.InvocationTarget
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.isHeldFormal
import org.jetbrains.kotlin.formver.core.embeddings.types.carriesObject
import org.jetbrains.kotlin.formver.core.parameterArguments
import org.jetbrains.kotlin.formver.core.signatureParameterSymbols
import org.jetbrains.kotlin.formver.intrinsics.plugin.ArrayBulk
import org.jetbrains.kotlin.formver.uniqueness.plugin.CallTransfer
import org.jetbrains.kotlin.formver.uniqueness.plugin.OperandMode

// The modes of operands. The uniqueness checker decides them for what the program writes, and `operandUses` reads its answer.
// Every other mode comes from one of the rules below, for code that the program does not write and for a body that the
// checker gives no answer about.

/** These modes as those of operands that the program does not write. */
internal fun List<OperandMode>.generated(): List<OperandUse> = map { OperandUse(it, denotes = null) }

/**
 * What the uniqueness checker says about [operands] at [site], by position. The rule for a `null` operand, which the program does
 * not write, is in [rules]. The rules are for every operand where there is no answer: a specification, a `@Pure` body and a class law
 * move no object, some bodies are not analyzed, and [StmtConversionContext.withoutCheckedModes] names code with no entries.
 */
internal fun StmtConversionContext.operandUses(
    site: FirElement, operands: List<FirExpression?>, rules: List<OperandMode>,
): List<OperandUse> {
    if (rules.size != operands.size) throw SnaktInternalException(
        site.source, "A call with ${rules.size} operands is written with ${operands.size}.",
    )
    val transfer = transferAt(site) ?: return rules.generated()
    return operands.zip(rules) { operand, rule ->
        if (operand == null) return@zip OperandUse(rule, denotes = null)
        val answer = transfer[operand]
            ?: throw SnaktInternalException(operand.source, "No mode recorded for operand ${operand.render()} of ${site.render()}.")
        OperandUse(answer.mode, operandPaths(operand, answer.paths))
    }
}

private fun StmtConversionContext.transferAt(site: FirElement): CallTransfer? {
    if (!allowsOpaqueExpression || inlinesIntoSpecification || lacksCheckedModes) return null
    val analysis = ownershipFrame.analysis ?: return null
    return analysis.callTransfer(site) ?: throw SnaktInternalException(site.source, "No operand modes recorded for ${site.render()}.")
}

/** The mode that the uniqueness checker gives [operand] at [site], or `null` where it gives no answer. */
internal fun StmtConversionContext.checkedMode(site: FirElement, operand: FirExpression): OperandMode? =
    transferAt(site)?.let {
        it[operand]?.mode ?: throw SnaktInternalException(operand.source, "No mode recorded for operand ${operand.render()} of ${site.render()}.")
    }

/** The use of [element], an argument for a vararg parameter of [call], which the callee may keep where the checker gives no answer. */
internal fun StmtConversionContext.elementUse(call: FirElement, element: FirExpression): OperandUse =
    operandUses(call, listOf(element), listOf(OperandMode.MayKeep)).single()

/**
 * What a call does with its operands, whose callee declares the modes [declared]. A call that the program writes takes the checker's
 * answer for each operand it writes. The rule for any other call, and any other operand such as an omitted argument, is [declared].
 */
internal fun StmtConversionContext.callUses(declared: List<OperandMode>): List<OperandUse> {
    val written = writtenOperands ?: return declared.generated()
    val site = callSite ?: throw SnaktInternalException(null, "Written operands without a call site.")
    return operandUses(site, written, declared)
}

/**
 * What the field store [target] does with the receiver and the value. An assignment that the program writes takes the checker's
 * answers. Its field need not be one of a receiver that it writes, as for a captured local, so only the value is certain to be
 * written.
 */
internal fun StmtConversionContext.storeUses(target: InvocationTarget.PropertyWrite): List<OperandUse> {
    val rules = generatedStoreModes(target)
    val written = writtenOperands ?: return rules.generated()
    val site = callSite ?: throw SnaktInternalException(null, "Written operands without a call site.")
    return operandUses(site, listOf(written.dropLast(1).singleOrNull(), written.last()), rules)
}

/** The operands that [this] call of [callee] writes, in the order of the formal arguments of [callee]. */
internal fun FirFunctionCall.writtenOperands(callee: FirFunctionSymbol<*>): List<FirExpression?> {
    val passed = parameterArguments(callee).toMap()
    return listOfNotNull(boundDispatchReceiver, extensionReceiver) + callee.signatureParameterSymbols.map { passed[it] }
}

internal fun FirFunctionCall.writtenOperands(): List<FirExpression?> =
    writtenOperands(toResolvedCallableSymbol() as FirFunctionSymbol<*>)

/** The receivers of [this] property access, in the order in which its accessor takes them. */
internal fun FirQualifiedAccessExpression.writtenReceivers(): List<FirExpression?> =
    listOfNotNull(dispatchReceiver, extensionReceiver) + contextArguments

/** What a callee may do with the argument that it takes for this formal parameter, as the parameter declares it. */
private val VariableEmbedding.declaredMode: OperandMode
    get() = when {
        isUnused || isHeldFormal -> OperandMode.Read
        isUnique -> if (isBorrowed) OperandMode.LendOwned else OperandMode.Give
        isBorrowed -> OperandMode.Lend
        else -> OperandMode.MayKeep
    }

/** The rule for a generated call of this callable's Viper method: each of the [count] arguments is taken as declared. */
internal fun NonInlineCallable.declaredModes(count: Int): List<OperandMode> = formalArgs.take(count).map { it.declaredMode }

/**
 * The rule for a generated call of this `@Pure` function with [count] arguments. It owns a `@Unique` argument until it returns,
 * and can keep any other only through a result that carries an object, unless the parameter is `@Borrowed`.
 */
internal fun NonInlineCallable.declaredPureModes(count: Int): List<OperandMode> = List(count) { index ->
    val formal = formalArgs.getOrNull(index)
    when {
        formal == null -> OperandMode.Read
        formal.isUnique -> OperandMode.LendOwned
        callableType.returnType.carriesObject && !formal.isBorrowed -> OperandMode.MayKeep
        else -> OperandMode.Read
    }
}

/** The rule for a generated call of this callable with [count] arguments. */
internal fun NonInlineCallable.generatedCallModes(count: Int): List<OperandMode> =
    if (isPure) declaredPureModes(count) else declaredModes(count)

/**
 * The rule for [count] operands of code that the program does not show, where the checker gives no answer: it only reads the
 * receiver, and may keep every argument. The indices in [borrowed] are of arguments that it may only write.
 */
internal fun unshownCalleeModes(count: Int, borrowed: Set<Int> = emptySet()): List<OperandMode> = List(count) { index ->
    when (index) {
        0 -> OperandMode.Read
        in borrowed -> OperandMode.Lend
        else -> OperandMode.MayKeep
    }
}

/**
 * The rule for a store that no assignment writes, such as a property initializer: the receiver is read, and the object that the
 * store is into takes ownership of the value when it keeps it as `@Unique`.
 */
internal fun generatedStoreModes(target: InvocationTarget.PropertyWrite): List<OperandMode> = listOf(
    OperandMode.Read,
    if (target.receiverOwned && target.field.isUnique) OperandMode.Give else OperandMode.MayKeep,
)

/** The rule for an element store that no call writes, such as an initializer of an array: the array may keep the value. */
internal val generatedElementStoreModes: List<OperandMode> = listOf(OperandMode.Read, OperandMode.Read, OperandMode.MayKeep)

/** The rule for the operands of a `StringBuilder` write without a checker's answer: they are only read. */
internal val unshownBuilderMode: OperandMode = OperandMode.Read

/**
 * The rule for an operand of the bulk operation [kind] on an array, where the checker gives no answer: the argument [name], or
 * the array where that is `null`.
 */
internal fun unshownBulkMode(kind: ArrayBulk, name: String?): OperandMode =
    if (kind == ArrayBulk.Fill && name == "element") OperandMode.MayKeep else OperandMode.Read

/** The rule for an argument of an inlined body that no call writes, such as an element: the body may keep it. */
internal val inlinedArgumentMode: OperandMode = OperandMode.MayKeep

/** The rule for the objects that a compiled default value, whose code the program does not show, may write. */
internal val defaultValueMode: OperandMode = OperandMode.Lend

/** The rule for the arguments of a library superclass constructor, for which the checker records no modes: it may keep them. */
internal val superclassArgumentMode: OperandMode = OperandMode.MayKeep

/** The rule for the operand of a callable reference's adapter, which Kotlin generates, when its target has no code to show. */
internal val adapterOperandMode: OperandMode = OperandMode.Read

/** The rule for the receiver of an unmodelled read without a checker's answer: it is only read. */
internal val unreadReceiverMode: OperandMode = OperandMode.Read

/** The rule for an operand of an `==` without a checker's answer: it may be kept when a call that the comparison makes may keep one. */
internal fun unshownComparisonMode(mayKeep: Boolean): OperandMode = if (mayKeep) OperandMode.MayKeep else OperandMode.Read

/** Whether the callee owns the object, for a time or for good. */
internal val OperandMode.takesOwnership: Boolean
    get() = this == OperandMode.Give || this == OperandMode.LendOwned

/** Whether the caller does not have the object back after the call. */
internal val OperandMode.givesUp: Boolean
    get() = this == OperandMode.Give || this == OperandMode.MayKeep
