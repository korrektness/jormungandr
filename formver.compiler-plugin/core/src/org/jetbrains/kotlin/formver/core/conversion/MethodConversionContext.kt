/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.locality.plugin.ConstructionPhases

import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirReceiverParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.formver.core.embeddings.LabelEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.callables.FunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.expression.CallableReferenceValue
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.EstablishConstruction
import org.jetbrains.kotlin.formver.core.embeddings.expression.PlaceholderVariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.ThrowsConditionCheck
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.names.FunctionResultVariableName
import org.jetbrains.kotlin.formver.core.names.ReturnLabelName
import org.jetbrains.kotlin.formver.core.names.ReturnVariableName


class ReturnTarget private constructor(val variable: VariableEmbedding, val label: LabelEmbedding?) {
    companion object {
        fun createForDepth(depth: Int, type: TypeEmbedding) = ReturnTarget(
            PlaceholderVariableEmbedding(ReturnVariableName(depth), type), LabelEmbedding(ReturnLabelName(depth))
        )

        fun createForPureFunction(type: TypeEmbedding) =
            ReturnTarget(PlaceholderVariableEmbedding(FunctionResultVariableName, type), null)
    }
}


/**
 * Context for converting a method body.
 *
 * We use the terms `register`, `resolve`, and `embed` a lot here. For consistency:
 * - `register` takes a name or symbol and an embedding and stores it.
 * - `resolve` takes a name and retrieves an already-existing embedding.
 * - `embed` takes a symbol and returns an embedding; this embedding may be existing or new.
 */
interface MethodConversionContext : ProgramConversionContext {
    val signature: FunctionSignature

    /** The declaration that writes the specification being converted, which can differ from the checked signature. */
    val specificationHolder: FirFunctionSymbol<*>? get() = null
    val wrapsIntArithmetic: Boolean
    val wrapsLongArithmetic: Boolean
    val wrapsNarrowing: Boolean

    /** Whether integer operations that do not wrap must prove their results representable. */
    val checksOverflow: Boolean
    val writesArraysPointwise: Boolean
    val defaultResolvedReturnTarget: ReturnTarget
    val isValidForForAllBlock: Boolean

    /** Uniqueness facts for the body being converted. */
    val ownershipFrame: OwnershipFrame

    /** The freshly allocated receiver whose fields construction can access before its invariant holds. */
    val constructionReceiver: ExpEmbedding? get() = null

    /** Whether other code may hold the [constructionReceiver], so that its fields can change at any time and nothing below it is owned. */
    val constructionShared: Boolean get() = false
    val constructionPhases: ConstructionPhases? get() = null
    val constructionBoundary: EstablishConstruction? get() = null

    fun capturedAccess(symbol: FirBasedSymbol<*>): org.jetbrains.kotlin.formver.core.embeddings.properties.PropertyAccessEmbedding?

    fun resolveCallableReference(symbol: FirPropertySymbol): CallableReferenceValue?
    fun registerCallableReference(symbol: FirPropertySymbol, value: CallableReferenceValue)

    /** The expression that reads of the receiver temporary [symbol] read again, or `null` when [symbol] is an ordinary local. */
    fun resolveReceiverAlias(symbol: FirPropertySymbol): FirExpression?
    fun registerReceiverAlias(symbol: FirPropertySymbol, alias: FirExpression?)
    fun resolveParameter(symbol: FirValueParameterSymbol): ExpEmbedding

    /** The primary constructor's parameter that [access] stands for in the constructor's preconditions; see [parameterReadBy]. */
    fun constructorParameterReadBy(access: FirPropertyAccessExpression): FirValueParameterSymbol?
    fun resolveLocal(symbol: FirVariableSymbol<*>): VariableEmbedding
    fun registerLocalProperty(symbol: FirPropertySymbol, viewOf: org.jetbrains.kotlin.formver.core.linearization.OwnedPath? = null)
    fun registerLocalVariable(symbol: FirVariableSymbol<*>, type: TypeEmbedding)

    /** The flag that holds once a lambda value capturing the local `var` [symbol] exists, if one can capture it. */
    fun sharedLocalFlag(symbol: FirPropertySymbol): VariableEmbedding?
    fun registerSharedLocalFlag(symbol: FirPropertySymbol, flag: VariableEmbedding)
    fun resolveDispatchReceiver(): ExpEmbedding?

    /** The `this` whose backing field `field` denotes in an accessor of [property]; `null` outside such an accessor. */
    fun resolveAccessorReceiver(property: FirPropertySymbol): ExpEmbedding?
    fun resolveExtensionReceiver(symbol: FirReceiverParameterSymbol): ExpEmbedding?

    fun <R> withScopeImpl(scopeDepth: ScopeIndex, action: () -> R): R
    fun addLoopIdentifier(labelName: String, index: Int)
    fun resolveLoopIndex(name: String): Int
    fun resolveNamedReturnTarget(labelName: String): ReturnTarget?
    fun retrievePropertiesAndParameters(): Sequence<VariableEmbedding>
}

fun MethodConversionContext.resolveReturnTarget(targetSourceName: String?): ReturnTarget =
    if (targetSourceName == null) defaultResolvedReturnTarget
    else resolveNamedReturnTarget(targetSourceName)
        ?: throw IllegalArgumentException("Cannot resolve returnTarget of $targetSourceName")

fun MethodConversionContext.embedLocalProperty(symbol: FirPropertySymbol): VariableEmbedding = resolveLocal(symbol)
fun MethodConversionContext.embedParameter(symbol: FirValueParameterSymbol): ExpEmbedding = resolveParameter(symbol)
fun MethodConversionContext.embedLocalVariable(symbol: FirVariableSymbol<*>): VariableEmbedding = resolveLocal(symbol)

fun MethodConversionContext.embedLocalSymbol(symbol: FirBasedSymbol<*>): ExpEmbedding = when (symbol) {
    is FirValueParameterSymbol -> embedParameter(symbol)
    is FirPropertySymbol -> resolveCallableReference(symbol) ?: embedLocalProperty(symbol)
    is FirVariableSymbol<*> -> embedLocalVariable(symbol)
    else -> throw IllegalArgumentException("Symbol $symbol cannot be embedded as a local symbol.")
}

/** A statement context of this method; [exceptionEscape] checks the exceptions that leave it. */
fun MethodConversionContext.statementCtxt(exceptionEscape: ThrowsConditionCheck? = null): StmtConversionContext =
    StmtConverter(this, exceptionEscape = exceptionEscape)
