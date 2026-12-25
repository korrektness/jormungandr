/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.expressions.FirBlock
import org.jetbrains.kotlin.fir.expressions.FirEqualityOperatorCall
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirSmartCastExpression
import org.jetbrains.kotlin.fir.expressions.FirStringConcatenationCall
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.expressions.FirVariableAssignment
import org.jetbrains.kotlin.fir.expressions.calleeReference
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.references.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.unwrapSubstitutionOverrides
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.functionCallArguments
import org.jetbrains.kotlin.formver.locality.plugin.receiverTemporaryInitializer
import org.jetbrains.kotlin.formver.readonly.plugin.isPureCall
import org.jetbrains.kotlin.formver.uniqueness.plugin.Path
import org.jetbrains.kotlin.formver.uniqueness.plugin.isCustom
import org.jetbrains.kotlin.name.StandardClassIds

/**
 * Decides how the receiver temporary that [block] declares is read, if it declares one (see
 * [receiverTemporaryInitializer]). Reads of the temporary read its initializer again when that gives the same object: the
 * initializer is a variable, `this`, or a chain of plain properties on one of them, and nothing evaluated before the last
 * read can change it. Otherwise the temporary is an ordinary local, which holds no ownership, so a changed initializer
 * that is an owned path is rejected.
 */
internal fun StmtConversionContext.registerReceiverTemporary(block: FirBlock) {
    val temporary = block.statements.firstOrNull() as? FirProperty ?: return
    val initializer = temporary.symbol.receiverTemporaryInitializer ?: return
    val alias = initializer.takeIf { it.isStablePath() && !mayChange(it, temporary, block) }
    registerReceiverAlias(temporary.symbol, alias)
}

private fun StmtConversionContext.mayChange(path: FirExpression, temporary: FirProperty, block: FirBlock): Boolean {
    val variables = path.variablesOnPath().ifEmpty { return false }
    val lastRead = block.statements.indexOfLast { it !== temporary && it.reads(temporary.symbol) }
    if (lastRead < 0) return false
    val evaluated = block.statements.subList(1, lastRead).flatMap { it.withDescendants() }
    val assigned = evaluated.any { it is FirVariableAssignment && it.assignsOneOf(variables) }

    val ownedPath = ownershipFrame.pathOf(path)?.takeIf {
        ownershipFrame.ownsAfter(temporary, it) || ownershipFrame.ownsBefore(block.statements[lastRead], it)
    } ?: return assigned || evaluated.any { runsUnknownCode(it) }
    if (assigned || evaluated.any { passesPrefixOf(ownedPath, it) }) {
        throw UnsupportedFeatureException(block.source, "a compound assignment or increment whose operands may assign a part of its receiver")
    }
    return false
}

private fun FirExpression.isStablePath(): Boolean = when (this) {
    is FirSmartCastExpression -> originalExpression.isStablePath()
    is FirThisReceiverExpression -> true
    is FirPropertyAccessExpression -> when (val symbol = calleeReference.symbol) {
        is FirValueParameterSymbol -> true
        is FirPropertySymbol -> symbol.isLocal ||
                symbol.unwrapSubstitutionOverrides().backingFieldSymbol != null && !symbol.isCustom && dispatchReceiver?.isStablePath() == true
        else -> false
    }
    else -> false
}

/** The `var`s that this stable path reads. */
private fun FirExpression.variablesOnPath(): List<FirPropertySymbol> = when (this) {
    is FirSmartCastExpression -> originalExpression.variablesOnPath()
    is FirPropertyAccessExpression ->
        listOfNotNull((calleeReference.symbol as? FirPropertySymbol)?.takeIf { it.isVar }) + dispatchReceiver?.variablesOnPath().orEmpty()
    else -> emptyList()
}

/** Whether this assigns one of [variables]. Properties are compared by name, since an override shares its base's storage. */
private fun FirVariableAssignment.assignsOneOf(variables: List<FirPropertySymbol>): Boolean {
    val target = calleeReference?.symbol as? FirPropertySymbol ?: return false
    return variables.any { if (it.isLocal) it == target else !target.isLocal && it.name == target.name }
}

private fun FirElement.withDescendants(): List<FirElement> = buildList {
    accept(object : FirVisitorVoid() {
        override fun visitElement(element: FirElement) {
            add(element)
            element.acceptChildren(this)
        }
    })
}

private fun FirElement.reads(symbol: FirPropertySymbol): Boolean =
    withDescendants().any { it is FirPropertyAccessExpression && it.calleeReference.symbol == symbol }

private val builtinValueClasses = StandardClassIds.primitiveTypes + StandardClassIds.unsignedTypes +
        StandardClassIds.primitiveArrayTypeByElementType.values + StandardClassIds.Array

/** Whether evaluating [element] itself, apart from its children, may run code that writes a variable. */
private fun StmtConversionContext.runsUnknownCode(element: FirElement): Boolean = when (element) {
    is FirFunctionCall -> !element.isPureCall(session) &&
            element.calleeReference.toResolvedCallableSymbol()?.callableId?.classId !in builtinValueClasses
    is FirEqualityOperatorCall, is FirStringConcatenationCall -> true
    is FirPropertyAccessExpression -> element.readsCustomProperty()
    else -> false
}

private fun FirPropertyAccessExpression.readsCustomProperty(): Boolean =
    (calleeReference.symbol as? FirPropertySymbol)?.let { !it.isLocal && it.isCustom } == true

/** Whether [element] is a call that receives an object on the way to [path], and so may assign a part of [path]. */
private fun StmtConversionContext.passesPrefixOf(path: Path, element: FirElement): Boolean {
    val passed = when (element) {
        is FirFunctionCall -> if (element.isPureCall(session)) return false else element.functionCallArguments
        is FirPropertyAccessExpression ->
            if (element.readsCustomProperty()) listOfNotNull(element.dispatchReceiver, element.extensionReceiver) + element.contextArguments
            else return false
        else -> return false
    }
    return passed.any { argument ->
        ownershipFrame.pathOf(argument)?.let { it.size < path.size && path.subList(0, it.size) == it } == true
    }
}
