/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.FirAnonymousFunction
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirPropertyAccessor
import org.jetbrains.kotlin.formver.common.PluginConfiguration
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.core.signatureParameterSymbols
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.types.isMarkedNullable
import org.jetbrains.kotlin.fir.declarations.utils.isInline
import org.jetbrains.kotlin.fir.declarations.utils.isLateInit
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.expression.BooleanLit
import org.jetbrains.kotlin.fir.unwrapUseSiteSubstitutionOverrides
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.common.externalSpecifications
import org.jetbrains.kotlin.formver.core.embeddings.callables.CompleteFunctionSignature
import org.jetbrains.kotlin.formver.core.isLemma
import org.jetbrains.kotlin.formver.core.isPure
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.ThrowsConditionCheck
import org.jetbrains.kotlin.formver.core.embeddings.expression.toConjunction
import org.jetbrains.kotlin.formver.core.purity.checkReadOnlyVarReads
import org.jetbrains.kotlin.formver.uniqueness.plugin.FunctionUniquenessAnalysis

/**
 * The `throwsOnlyIf` condition of [symbol] over the parameters of [signature], or `null` when it has none. An
 * unsupported block is reported at the block when [reported] is set, and at the call otherwise.
 */
internal fun ProgramConverter.throwsConditionOf(
    symbol: FirFunctionSymbol<*>,
    signature: NamedFunctionSignature,
    returnTarget: ReturnTarget,
    reported: Boolean,
): ExpEmbedding? {
    val specification = symbol.checkedSpecification(session, checkerContext) ?: return null
    val analysis = specificationAnalysis(specification)
    val conditions = convertThrowsCondition(specification, signature, returnTarget, analysis, reported) ?: return null
    @OptIn(SymbolInternals::class) val declaration = symbol.unwrapUseSiteSubstitutionOverrides().fir
    val allowsShared = !symbol.isSynchronized(session)
    checkVarReads(declaration, analysis) { source ->
        conditions.forEach { it.checkReadOnlyVarReads(source, this, allowsShared = allowsShared, pictures = typeResolver.pictures) }
    }
    return conditions.toConjunction()
}

/** The check that an exception may leave the code whose signature this is, which an error names as [symbol]; `null` when nothing is checked. */
internal fun CompleteFunctionSignature.exceptionEscape(symbol: FirBasedSymbol<*>): ThrowsConditionCheck? =
    bodyThrowsCondition?.let { ThrowsConditionCheck(it, formalArgs, symbol, exceptionFree = exceptionFree) }

/**
 * What a signature says of the exceptions that leave its body: the values of [CompleteFunctionSignature.throwsOnlyIf] and
 * [CompleteFunctionSignature.exceptionFree].
 */
internal class ExceptionCondition private constructor(val throwsOnlyIf: ExpEmbedding?, val exceptionFree: Boolean) {
    companion object {
        /** The default of a declaration that is exception-free without a `throwsOnlyIf` block: no exception leaves its body. */
        fun exceptionFreeDefault(): ExceptionCondition = ExceptionCondition(BooleanLit(false), exceptionFree = true)

        /**
         * The condition of a declaration whose `throwsOnlyIf` block gives [written], which is `null` without a block:
         * [written], or else [exceptionFreeDefault] where [exceptionFreeByDefault] holds, or else no condition.
         */
        fun of(written: ExpEmbedding?, exceptionFreeByDefault: () -> Boolean): ExceptionCondition = when {
            written != null -> ExceptionCondition(written, exceptionFree = false)
            exceptionFreeByDefault() -> exceptionFreeDefault()
            else -> ExceptionCondition(null, exceptionFree = false)
        }
    }
}

/** [this] signature with [condition] as what it says of the exceptions that leave its body. */
internal fun NonInlineFunctionSignature.withExceptionCondition(condition: ExceptionCondition): NonInlineFunctionSignature =
    copy(throwsOnlyIf = condition.throwsOnlyIf, exceptionFree = condition.exceptionFree)

/**
 * The exception condition of [symbol] over the parameters of [signature]: its `throwsOnlyIf` block, or the default that
 * [exceptionFreeByDefault] gives it.
 */
internal fun ProgramConversionContext.exceptionConditionOf(
    symbol: FirFunctionSymbol<*>, signature: NamedFunctionSignature, returnTarget: ReturnTarget,
): ExceptionCondition =
    ExceptionCondition.of(embedThrowsCondition(symbol, signature, returnTarget)) { exceptionFreeByDefault(symbol, signature.isPure) }

/**
 * Whether [symbol], which has no `throwsOnlyIf` condition, is exception-free by default: it is a `@Lemma` function of
 * the compiled sources, or the option is set and it is an impure function or constructor of the compiled sources, not
 * an external specification model. A constructor is exception-free only when its class's construction is verified.
 */
internal fun ProgramConversionContext.exceptionFreeByDefault(symbol: FirFunctionSymbol<*>, pure: Boolean): Boolean {
    if (!symbol.isExceptionFreeByDefault(config, session, pure)) return false
    if (symbol !is FirConstructorSymbol) return true
    val owner = symbol.resolvedReturnType.toRegularClassSymbol(session) ?: return false
    return constructorFactsJustified(owner)
}

/** What [ProgramConversionContext.exceptionFreeByDefault] says of this declaration before a constructor's class is consulted. */
internal fun FirFunctionSymbol<*>.isExceptionFreeByDefault(config: PluginConfiguration, session: FirSession, pure: Boolean): Boolean =
    !pure && (config.exceptionFreeByDefault || isLemma(session)) && origin == FirDeclarationOrigin.Source &&
        session.externalSpecifications?.isModel(this) != true

/**
 * Whether [value] is a function parameter that Kotlin inlines, one that is neither `noinline` nor of a nullable type, of
 * the inline function whose own program this is. What a
 * call of such a parameter raises is checked in each caller, where the body is inlined with the lambda that the caller
 * passes.
 */
internal fun StmtConversionContext.isInlinedParameterOfCheckedFunction(value: ExpEmbedding?): Boolean {
    val escape = exceptionEscape ?: return false
    val function = escape.declaration as? FirNamedFunctionSymbol ?: return false
    val variable = value?.ignoringMetaNodes() as? VariableEmbedding ?: return false
    if (!function.isInline) return false
    val parameters = function.signatureParameterSymbols
    return escape.args.takeLast(parameters.size).zip(parameters).any { (formal, parameter) ->
        formal.name == variable.name && !parameter.isNoinline && !parameter.resolvedReturnType.isMarkedNullable
    }
}

/**
 * [signature], which the body of the lambda or anonymous function [function] proves, with the default condition of a
 * function that is exception-free by default. A `throwsOnlyIf` block in such a body is an unsupported construct.
 */
internal fun ProgramConversionContext.withLambdaThrowsCondition(
    function: FirAnonymousFunction, signature: NonInlineFunctionSignature,
): NonInlineFunctionSignature {
    function.ownSpecification()?.throwsOnlyIf?.let { throw UnsupportedFeatureException(it.source, "`throwsOnlyIf` on a lambda") }
    return if (!exceptionFreeByDefault(function.symbol, signature.isPure)) signature
    else signature.withExceptionCondition(ExceptionCondition.exceptionFreeDefault())
}

/**
 * Whether the accessors of this property are exception-free by default: its functions are, and its accessors are those
 * that the sources write or that Kotlin generates for a backing field. A delegated property runs the accessors of its
 * delegate, and the getter of a `lateinit` property throws while the property is unassigned.
 */
internal fun FirPropertySymbol.hasExceptionFreeAccessors(config: PluginConfiguration, session: FirSession): Boolean =
    config.exceptionFreeByDefault && unwrapFakeOverrides().let { declared ->
        declared.origin == FirDeclarationOrigin.Source && !declared.hasDelegate && !declared.isLateInit &&
            !declared.isPure(session) && session.externalSpecifications?.isModel(declared) != true
    }

/**
 * [header], the signature that callers of an accessor of [property] use, with the default condition of an accessor
 * that is exception-free by default.
 */
internal fun ProgramConversionContext.withAccessorThrowsCondition(
    property: FirPropertySymbol, header: NonInlineFunctionSignature,
): NonInlineFunctionSignature =
    if (header.isPure || header.throwsOnlyIf != null || !property.hasExceptionFreeAccessors(config, session)) header
    else header.withExceptionCondition(ExceptionCondition.exceptionFreeDefault())

/**
 * The result of [action], which converts the body of the accessor [declaration], with the exits of that body checked
 * against the condition of [header]. A `throwsOnlyIf` block on an accessor is an unsupported construct, and so is a
 * `preconditions` or `postconditions` block on a getter, whose callers use no contract.
 */
internal fun <R> StmtConversionContext.withAccessorEscape(
    declaration: FirPropertyAccessor, header: CompleteFunctionSignature, action: StmtConversionContext.() -> R,
): R {
    declaration.ownSpecification()?.throwsOnlyIf?.let {
        throw UnsupportedFeatureException(it.source, "`throwsOnlyIf` on a property accessor")
    }
    if (declaration.isGetter) declaration.ownSpecification()?.let { it.precond ?: it.postcond }?.let {
        throw UnsupportedFeatureException(it.source, "a contract on a getter")
    }
    return withExceptionEscape(header.exceptionEscape(declaration.propertySymbol), action)
}

/**
 * The conditions of the `throwsOnlyIf` block of [specification] over the parameters of [signature], read in the entry
 * state, or `null` when it has none. The block is an unsupported construct on a pure function and on a lemma; its
 * source is given when [reported] is set.
 */
private fun ProgramConversionContext.convertThrowsCondition(
    specification: UserSpecification,
    signature: NamedFunctionSignature,
    returnTarget: ReturnTarget,
    holderAnalysis: FunctionUniquenessAnalysis?,
    reported: Boolean,
): List<ExpEmbedding>? {
    val (holder, firSpec) = specification
    val block = firSpec.throwsOnlyIf ?: return null
    if (signature.isPure) {
        throw UnsupportedFeatureException(block.source.takeIf { reported }, "`throwsOnlyIf` on a `@Pure` function")
    }
    if (signature.symbol?.isLemma(session) == true) {
        throw UnsupportedFeatureException(block.source.takeIf { reported }, "`throwsOnlyIf` on a `@Lemma` function")
    }
    val (preconditionContext, _) = createContractConversionContext(holder.symbol, signature, firSpec, returnTarget, holderAnalysis)
    return preconditionContext.withOldState(OldState.Current) { collectInvariants(block) }
}
