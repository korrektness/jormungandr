/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.locality.plugin.ConstructionPhases
import org.jetbrains.kotlin.formver.common.OverflowChecks
import org.jetbrains.kotlin.formver.common.SemanticOptIn

import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.formver.core.embeddings.properties.PropertyAccessEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertyAccessorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirReceiverParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.formver.core.embeddings.callables.FunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignature
import org.jetbrains.kotlin.formver.core.isLaw
import org.jetbrains.kotlin.formver.core.embeddings.expression.CallableReferenceValue
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.EstablishConstruction
import org.jetbrains.kotlin.formver.core.embeddings.expression.FirVariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding

/**
 * The symbol resolution data for a single method.
 *
 * Method converters are chained syntactically; the converter of a lambda has the method that the lambda is defined in as a parent.
 * In general, however, a callee inline function does *not* in general have its caller as a parent: this is because an inlined
 * function does not have access to the variables of its caller, so it does not make sense to have symbol resolution pass through it.
 *
 * We're using the term `MethodConverter` here for consistency with the `XConverter` implementing `XConversionContext`.
 * Really, this class doesn't do any conversion itself, it just provides information for the `StmtConverter`
 * to get its work done.
 */
class MethodConverter(
    private val programCtx: ProgramConversionContext,
    override val signature: FunctionSignature,
    private val paramResolver: ParameterResolver,
    scopeDepth: ScopeIndex,
    override val ownershipFrame: OwnershipFrame,
    private val parent: MethodConversionContext? = null,
    private val captures: Map<FirBasedSymbol<*>, PropertyAccessEmbedding> = emptyMap(),
    override val constructionReceiver: ExpEmbedding? = null,
    override val constructionShared: Boolean = false,
    override val constructionPhases: ConstructionPhases? = null,
    override val constructionBoundary: EstablishConstruction? = null,
    override val specificationHolder: FirFunctionSymbol<*>? = null,
) : MethodConversionContext, ProgramConversionContext by programCtx {
    override val wrapsIntArithmetic: Boolean =
        (signature as? NamedFunctionSignature)?.symbol?.let { it.wrapsIntArithmetic(session) || it.wrapsHashCode(session) } == true

    override val wrapsLongArithmetic: Boolean =
        (signature as? NamedFunctionSignature)?.symbol?.wrapsLongArithmetic(session) == true

    override val wrapsNarrowing: Boolean =
        (signature as? NamedFunctionSignature)?.symbol?.wrapsNarrowing(session) == true

    override val checksOverflow: Boolean =
        config.overflowChecks == OverflowChecks.ALL || parent?.checksOverflow == true ||
            (signature as? NamedFunctionSignature)?.symbol?.isLaw(session) == true

    override val writesArraysPointwise: Boolean =
        (signature as? NamedFunctionSignature)?.symbol?.writesArraysPointwise(session) == true ||
            parent?.writesArraysPointwise == true

    init {
        (signature as? NamedFunctionSignature)?.symbol?.let {
            if (it.wrapsIntArithmetic(session)) trust.recordWrappingArithmetic(it, SemanticOptIn.Kind.WRAPPING_INT)
            if (it.wrapsHashCode(session)) trust.recordWrappingArithmetic(it, SemanticOptIn.Kind.WRAPPING_HASHCODE)
            if (wrapsLongArithmetic) trust.recordWrappingArithmetic(it, SemanticOptIn.Kind.WRAPPING_LONG)
            if (wrapsNarrowing) trust.recordWrappingArithmetic(it, SemanticOptIn.Kind.WRAPPING_NARROWING)
        }
    }

    private var propertyResolver = PropertyResolver(scopeDepth)

    override val isValidForForAllBlock: Boolean
        get() = !propertyResolver.canCreateLocals

    override fun <R> withScopeImpl(scopeDepth: ScopeIndex, action: () -> R): R {
        propertyResolver = propertyResolver.innerScope(scopeDepth)
        val result = action()
        propertyResolver = propertyResolver.parent!!
        return result
    }

    override fun addLoopIdentifier(labelName: String, index: Int) {
        propertyResolver = propertyResolver.addLoopIdentifier(labelName, index)
    }

    override fun resolveLoopIndex(name: String): Int =
        propertyResolver.tryResolveLoopName(name) ?: throw IllegalArgumentException("Loop $name not found in scope.")

    override fun resolveLocal(symbol: FirVariableSymbol<*>): VariableEmbedding =
        propertyResolver.tryResolveLocalProperty(symbol)
            ?: (symbol as? FirPropertySymbol)?.let(callableReferences::get)?.unsupportedUse()
            ?: parent?.resolveLocal(symbol)
            ?: throw IllegalArgumentException("Property ${symbol.name} not found in scope.")

    override fun registerLocalProperty(symbol: FirPropertySymbol, viewOf: org.jetbrains.kotlin.formver.core.linearization.OwnedPath?) {
        if (symbol.name.isSpecial)
            propertyResolver.registerSpecialProperty(symbol, freshAnonVar(embedType(symbol.resolvedReturnType)).let {
                FirVariableEmbedding(it.name, it.type, symbol)
            })
        else
            propertyResolver.registerLocalProperty(symbol, embedType(symbol.resolvedReturnType))
        ownershipFrame.analysis?.borrowedSource(symbol)?.let { source ->
            val variable = resolveLocal(symbol) as org.jetbrains.kotlin.formver.core.embeddings.expression.FirVariableEmbedding
            propertyResolver.registerSpecialProperty(symbol, variable.copy(viewOf = viewOf, viewSource = source))
        }
    }

    override fun registerLocalVariable(symbol: FirVariableSymbol<*>, type: TypeEmbedding) {
        propertyResolver.registerLocalVariable(symbol, type)
    }

    private val callableReferences = mutableMapOf<FirPropertySymbol, CallableReferenceValue>()

    override fun resolveCallableReference(symbol: FirPropertySymbol): CallableReferenceValue? =
        callableReferences[symbol] ?: parent?.resolveCallableReference(symbol)

    override fun registerCallableReference(symbol: FirPropertySymbol, value: CallableReferenceValue) {
        callableReferences[symbol] = value
    }

    private val receiverAliases = mutableMapOf<FirPropertySymbol, FirExpression?>()

    override fun resolveReceiverAlias(symbol: FirPropertySymbol): FirExpression? =
        if (symbol in receiverAliases) receiverAliases[symbol] else parent?.resolveReceiverAlias(symbol)

    override fun registerReceiverAlias(symbol: FirPropertySymbol, alias: FirExpression?) {
        receiverAliases[symbol] = alias
    }

    private val sharedLocalFlags = mutableMapOf<FirPropertySymbol, VariableEmbedding>()

    override fun sharedLocalFlag(symbol: FirPropertySymbol): VariableEmbedding? =
        sharedLocalFlags[symbol] ?: parent?.sharedLocalFlag(symbol)

    override fun registerSharedLocalFlag(symbol: FirPropertySymbol, flag: VariableEmbedding) {
        sharedLocalFlags[symbol] = flag
    }

    override fun capturedAccess(symbol: FirBasedSymbol<*>): PropertyAccessEmbedding? =
        captures[symbol] ?: parent?.capturedAccess(symbol)

    override fun resolveParameter(symbol: FirValueParameterSymbol): ExpEmbedding =
        paramResolver.tryResolveParameter(symbol) ?: parent?.resolveParameter(symbol)
        ?: throw IllegalArgumentException("Parameter ${symbol.name} not found in scope.")

    override fun constructorParameterReadBy(access: FirPropertyAccessExpression): FirValueParameterSymbol? =
        (specificationHolder as? FirConstructorSymbol)?.parameterReadBy(access) ?: parent?.constructorParameterReadBy(access)

    override fun resolveDispatchReceiver(): ExpEmbedding? =
        paramResolver.tryResolveDispatchReceiver() ?: parent?.resolveDispatchReceiver()

    override fun resolveAccessorReceiver(property: FirPropertySymbol): ExpEmbedding? {
        val accessor = (signature as? NamedFunctionSignature)?.symbol as? FirPropertyAccessorSymbol
        return if (accessor?.propertySymbol == property) paramResolver.tryResolveDispatchReceiver()
            else parent?.resolveAccessorReceiver(property)
    }

    override fun resolveExtensionReceiver(symbol: FirReceiverParameterSymbol): ExpEmbedding? =
        paramResolver.tryResolveExtensionReceiver(symbol) ?: parent?.resolveExtensionReceiver(symbol)

    override val defaultResolvedReturnTarget = paramResolver.defaultResolvedReturnTarget
    override fun resolveNamedReturnTarget(labelName: String): ReturnTarget? =
        paramResolver.resolveNamedReturnTarget(labelName) ?: parent?.resolveNamedReturnTarget(labelName)

    override fun retrievePropertiesAndParameters(): Sequence<VariableEmbedding> = sequence {
        yieldAll(propertyResolver.retrieveAllProperties())
        yieldAll(paramResolver.retrieveAllParams())
        parent?.retrievePropertiesAndParameters()?.let { yieldAll(it) }
    }
}
