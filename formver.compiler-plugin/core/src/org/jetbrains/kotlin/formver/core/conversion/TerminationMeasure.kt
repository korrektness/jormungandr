/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.expressions.FirVarargArgumentsExpression
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.types.isInt
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.formver.common.Failure
import org.jetbrains.kotlin.formver.common.FailureKind
import org.jetbrains.kotlin.formver.common.TerminationCondition
import org.jetbrains.kotlin.formver.common.TerminationRule
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignature
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.AssumedTerminating
import org.jetbrains.kotlin.formver.viper.ast.Domain
import org.jetbrains.kotlin.formver.viper.ast.Function
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirReturnExpression
import org.jetbrains.kotlin.fir.expressions.FirStatement
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.resolve.ScopeSession
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.formver.core.domains.ReferenceDepthDomain
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain
import org.jetbrains.kotlin.formver.core.domains.TerminationDomains
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.isFormverFunctionNamed
import org.jetbrains.kotlin.formver.core.isLemma
import org.jetbrains.kotlin.formver.core.linearization.ownedPath
import org.jetbrains.kotlin.formver.core.linearization.pureToViper
import org.jetbrains.kotlin.formver.viper.ast.Exp

/** The measures a `decreases` call gives a function or a loop, compared lexicographically. */
data class TerminationMeasure(val parts: List<Part>, val source: KtSourceElement?) {
    /** Objects use either their owned predicate nesting or their immutable constructor depth. */
    enum class Kind { INT, OWNED, DEPTH }

    data class Part(val measure: ExpEmbedding, val kind: Kind)

    /**
     * A nullable owned measure is preceded by whether it is non-null. A call on `null` then decreases the measure
     * without reading the predicate instance, which needs permission to the predicate.
     */
    fun toViper(typeResolver: TypeResolver): Exp.DecreasesTuple = Exp.DecreasesTuple(parts.flatMap { part ->
        when (part.kind) {
            Kind.INT -> listOf(part.measure.pureToViper(toBuiltin = true, typeResolver))
            Kind.DEPTH -> listOf(ReferenceDepthDomain.of(part.measure.pureToViper(toBuiltin = false, typeResolver)))
            Kind.OWNED -> {
                val reference = part.measure.pureToViper(toBuiltin = false, typeResolver)
                val instance = Exp.PredicateInstance((part.measure.type.pretype as ClassTypeEmbedding).uniquePredicateName,
                    listOf(reference), TerminationDomains.PredicateInstance.type)
                if (part.measure.type.isNullable) listOf(Exp.NeCmp(reference, RuntimeTypeDomain.nullValue()), instance)
                else listOf(instance)
            }
        }
    })

    /** Measures of an executable function, as builtin integers. */
    fun methodValues(typeResolver: TypeResolver): List<Exp> = parts.map { part ->
        when (part.kind) {
            Kind.INT -> part.measure.pureToViper(toBuiltin = true, typeResolver)
            Kind.DEPTH -> ReferenceDepthDomain.of(part.measure.pureToViper(toBuiltin = false, typeResolver))
            Kind.OWNED -> error("A method cannot use an owned predicate measure")
        }
    }
}

/**
 * Whether the integer measures [new] are lexicographically smaller than [old], bounded below by zero, over the
 * positions both have. Measures equal on those positions are not smaller.
 */
fun lexicographicDecrease(new: List<Exp>, old: List<Exp>): Exp =
    new.zip(old).foldRight<Pair<Exp, Exp>, Exp>(Exp.BoolLit(false)) { (n, o), rest ->
        Exp.Or(Exp.And(Exp.GeCmp(o, Exp.IntLit(0)), Exp.LtCmp(n, o)), Exp.And(Exp.EqCmp(n, o), rest))
    }

/**
 * Converts [call], a `decreases` call. With [intOnly], only integers are allowed; with [pureFunction], owned measures
 * use predicates. An ill-formed measure is passed to [report], and the result is `null`.
 */
fun TypeResolver.convertMeasure(
    call: FirFunctionCall, context: StmtConversionContext, intOnly: Boolean, pureFunction: Boolean = false,
    report: (KtSourceElement?, TerminationRule) -> Unit,
): TerminationMeasure? {
    val arguments = (call.arguments.singleOrNull() as? FirVarargArgumentsExpression)?.arguments.orEmpty()
    val parts = arguments.map { argument ->
        val measure = context.withSpecification { argument.accept(StmtConversionVisitor, this) }
        val kind = when {
            argument.resolvedType.isInt -> TerminationMeasure.Kind.INT
            intOnly -> return null.also { report(argument.source, TerminationRule.INT_MEASURE) }
            !pureFunction -> if (argument.resolvedType.isConstructorDepthMeasure(context.session)) {
                TerminationMeasure.Kind.DEPTH.also { usesReferenceDepth = true }
            } else return null.also { report(argument.source, TerminationRule.METHOD_MEASURE_TYPE) }
            (measure.type.pretype as? ClassTypeEmbedding)?.let { !isInterface(it) } == true -> when {
                measure.ownedPath()?.root?.isUnique == true -> TerminationMeasure.Kind.OWNED
                else -> TerminationMeasure.Kind.DEPTH.also { usesReferenceDepth = true }
            }
            else -> return null.also { report(argument.source, TerminationRule.MEASURE_TYPE) }
        }
        TerminationMeasure.Part(measure, kind)
    }
    return TerminationMeasure(parts, call.source)
}

internal fun ConeKotlinType.isConstructorDepthMeasure(session: FirSession): Boolean =
    toRegularClassSymbol(session)?.isOrdinarySourceClass() == true

/** The `decreases` call this statement makes, also as the result of a lambda. */
fun FirStatement.decreasesCall(): FirFunctionCall? {
    val call = (this as? FirReturnExpression)?.result ?: this
    if (call !is FirFunctionCall) return null
    val symbol = call.toResolvedCallableSymbol() as? FirFunctionSymbol<*> ?: return null
    return call.takeIf { symbol.isFormverFunctionNamed("decreases") }
}

/** The measures of a program's functions, and the Viper declarations the measures of `@Pure` functions need. */
internal class TerminationMeasures(private val typeResolver: TypeResolver, private val scopeSession: ScopeSession) {
    private val byFunction = mutableMapOf<SymbolicName, TerminationMeasure>()

    val measures: Map<SymbolicName, TerminationMeasure>
        get() = byFunction

    private val cycles = mutableMapOf<SymbolicName, Set<FirFunctionSymbol<*>>>()

    /** The functions of the recursion cycle of the termination-checked function [name], whose calls must decrease its measure. */
    fun cycleOf(name: SymbolicName): Set<FirFunctionSymbol<*>> = cycles[name].orEmpty()

    private val checked = mutableSetOf<FirFunctionSymbol<*>>()

    /** Whether [symbol] is termination-checked, as [checkCalls] found. */
    fun isChecked(symbol: FirFunctionSymbol<*>?): Boolean = symbol in checked

    /**
     * Makes [symbol], with [signature], termination-checked when it is a lemma, or has a measure and is not `@Pure`:
     * records its recursion cycle, and passes each call it cannot show to terminate to [report]. A failure at a node without
     * a source position is reported at [symbol].
     */
    fun checkCalls(
        signature: NamedFunctionSignature, symbol: FirFunctionSymbol<*>, session: FirSession,
        trust: TrustedAssumptionCollector, report: (Failure) -> Unit,
    ) {
        if (signature.isPure || signature.name !in byFunction && !symbol.isLemma(session)) return
        checked += symbol
        cycles[signature.name] = TerminationGraph(session, scopeSession, trust::recordAssumedTermination) { trust.recordOptOut(it) }
            .cycleOf(symbol) { source, rule, name ->
            report(Failure(FailureKind.TERMINATION_NOT_ESTABLISHED, source ?: symbol.source, TerminationCondition(rule, listOfNotNull(name))))
        }
    }

    /**
     * Records the measure of [calls], the `decreases` calls among the preconditions of [signature]. An ill-formed
     * measure is passed to [report] and treated as absent.
     */
    fun embed(
        signature: NamedFunctionSignature, calls: List<FirFunctionCall>, context: StmtConversionContext,
        report: (KtSourceElement?, TerminationRule) -> Unit,
    ) {
        val call = calls.firstOrNull() ?: return
        if (calls.size > 1) return report(calls[1].source, TerminationRule.DUPLICATE)
        typeResolver.convertMeasure(call, context, intOnly = false, pureFunction = signature.isPure, report = report)
            ?.let { byFunction[signature.name] = it }
    }

    companion object {
        /** The orders that the measures of [functions] use. */
        fun domains(functions: Collection<Function>): List<Domain> {
            val types = functions.flatMap { it.pres }.filterIsInstance<Exp.DecreasesTuple>()
                .flatMap { it.measures }.map { it.type }.toSet()
            return TerminationDomains.required(types)
        }

        /**
         * When a function has a measure, Silver's termination plugin fails every call it makes to a function without
         * a termination specification. The others are assumed to terminate: none of them is recursive with a
         * definition.
         */
        fun withTerminationSpecifications(functions: List<Function>): List<Function> {
            fun Function.measured() = pres.any { it is Exp.DecreasesTuple }
            if (functions.none { it.measured() }) return functions
            return functions.map { if (it.measured() || it.pres.any { pre -> pre is Exp.DecreasesWildcard }) it else AssumedTerminating(it) }
        }
    }
}
