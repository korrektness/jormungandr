/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.common.Failure
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.symbols.impl.FirEnumEntrySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.common.PluginConfiguration
import org.jetbrains.kotlin.formver.core.diagnostics.ErrorCollectionContext
import org.jetbrains.kotlin.formver.core.embeddings.callables.CallableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.callables.CompleteFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.FunctionContract
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.expression.AnonymousBuiltinVariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.AnonymousVariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.PropertyEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.FunctionTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.names.CatchLabelName
import org.jetbrains.kotlin.formver.core.names.TryExitLabelName
import org.jetbrains.kotlin.formver.core.names.InlineEntryLabelName
import org.jetbrains.kotlin.formver.uniqueness.plugin.FunctionUniquenessAnalysis
import org.jetbrains.kotlin.formver.viper.NameResolver
import org.jetbrains.kotlin.formver.viper.SymbolicName

/** Checks that wait until every body is converted, when it is known which `@Pure` functions take [Pictures]. */
interface DeferredChecks {
    /** Has [runDeferredChecks] run [check]. */
    fun checkAfterConversion(check: () -> Unit)
    fun runDeferredChecks()
}

class DeferredCheckList : DeferredChecks {
    private val checks = mutableListOf<() -> Unit>()

    override fun checkAfterConversion(check: () -> Unit) {
        checks += check
    }

    override fun runDeferredChecks() = checks.forEach { it() }
}

interface ProgramConversionContext : ErrorCollectionContext, LoopInvariantAttachments, OpenLoops, LambdaValueRegistry, DeferredChecks {
    val executionAudit: ExecutionAudit

    val config: PluginConfiguration

    val session: FirSession

    /** The context of the checker that runs the conversion, through which uniqueness and locality are resolved. */
    val checkerContext: CheckerContext

    /**
     * The class whose constructors this program proves. Here its constructors take every stored argument, so the
     * proof covers the whole representation; elsewhere a law-free class lets the caller keep an unreachable one.
     */
    val provenConstruction: FirRegularClassSymbol? get() = null

    /** The enum whose constructors this program also proves for arguments that no entry passes. */
    val freelyConstructedEnum: FirRegularClassSymbol? get() = null

    val whileIndexProducer: SimpleFreshEntityProducer<Int>
    val catchLabelNameProducer: SimpleFreshEntityProducer<CatchLabelName>
    val tryExitLabelNameProducer: SimpleFreshEntityProducer<TryExitLabelName>
    val inlineEntryLabelNameProducer: SimpleFreshEntityProducer<InlineEntryLabelName>
    val scopeIndexProducer: SimpleFreshEntityProducer<ScopeIndex.Indexed>

    val anonVarProducer: FreshEntityProducer<AnonymousVariableEmbedding, TypeEmbedding>
    val anonBuiltinVarProducer: FreshEntityProducer<AnonymousBuiltinVariableEmbedding, TypeEmbedding>
    val returnTargetProducer: FreshEntityProducer<ReturnTarget, TypeEmbedding>
    val nameResolver: NameResolver
    val typeResolver: TypeResolver
    val convertedBodyResolver: ConvertedBodyResolver
    val linearizedBodyResolver: LinearizedBodyResolver

    fun liftedLambda(expression: FirExpression): LiftedLambda?

    /** The captures of the local function or class [declaration]. */
    fun captureScope(declaration: org.jetbrains.kotlin.fir.declarations.FirDeclaration): CaptureScope

    /** The captures that the body of the registered declaration reads, with the facts of their declaration sites. */
    val bodyScope: CaptureScope?
    fun lookupFunctionSignature(name: SymbolicName): CompleteFunctionSignature?

    fun embedAnyFunction(symbol: FirFunctionSymbol<*>): CallableEmbedding

    /** The trusted assumptions that the program relies on, beyond the declarations it verifies. */
    val trust: TrustedAssumptionCollector

    /**
     * Whether the body being converted is that of a termination-checked function, so that its loops need a variant.
     */
    val checksTermination: Boolean

    /** Reports [failure], a termination obligation that conversion finds unmet; the declaration is still verified. */
    fun reportTerminationFailure(failure: Failure)

    fun embedType(type: ConeKotlinType): TypeEmbedding
    fun embedCallableResult(symbol: FirFunctionSymbol<*>): TypeEmbedding
    fun embedFunctionPretype(symbol: FirFunctionSymbol<*>): FunctionTypeEmbedding
    fun embedType(exp: FirExpression): TypeEmbedding = embedType(exp.resolvedType)
    fun embedProperty(symbol: FirPropertySymbol): PropertyEmbedding

    /** The backing field of the member property [symbol], which its accessors read and write as `field`. */
    fun embedBackingField(symbol: FirPropertySymbol): FieldEmbedding

    /**
     * An enum entry as an opaque value of its enum type: a call of an abstract pure function without arguments.
     */
    fun embedEnumEntry(symbol: FirEnumEntrySymbol): ExpEmbedding
    fun embedObjectInstance(symbol: FirRegularClassSymbol): ExpEmbedding
    fun embedContract(
        symbol: FirFunctionSymbol<*>, signature: NamedFunctionSignature, returnTarget: ReturnTarget
    ): FunctionContract

    /** The `throwsOnlyIf` condition of [symbol] over the parameters of [signature], or `null` when it has none. */
    fun embedThrowsCondition(
        symbol: FirFunctionSymbol<*>, signature: NamedFunctionSignature, returnTarget: ReturnTarget
    ): ExpEmbedding?

    /**
     * Returns true if the property has default behavior. That is:
     * It cannot be overwritten and does not have custom getters or setters
     */
    fun isGuaranteedDefaultProperty(symbol: FirPropertySymbol): Boolean

    /**
     * The uniqueness checker's facts for the body of [symbol]. `null` when it has no body or has uniqueness or
     * locality errors.
     */
    fun uniquenessAnalysisOf(symbol: FirFunctionSymbol<*>): FunctionUniquenessAnalysis?
}

fun ProgramConversionContext.freshAnonVar(type: TypeEmbedding): VariableEmbedding = anonVarProducer.getFresh(type)
fun ProgramConversionContext.freshAnonBuiltinVar(type: TypeEmbedding): VariableEmbedding =
    anonBuiltinVarProducer.getFresh(type)
