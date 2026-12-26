/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.core.contextAndExplicitArguments
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.formver.core.parameterArguments
import org.jetbrains.kotlin.formver.core.signatureParameterSymbols
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpWrapper
import org.jetbrains.kotlin.formver.core.embeddings.expression.RepresentationObserverCall
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.isLaw
import org.jetbrains.kotlin.formver.core.linearization.SharedLinearizationState
import org.jetbrains.kotlin.formver.core.linearization.PureFunBodyLinearizer
import org.jetbrains.kotlin.formver.core.linearization.toLinearizable
import org.jetbrains.kotlin.formver.viper.ast.Exp

/**
 * Expands receiver observations without requiring the predicate being defined. With [sharedLawFields], the receiver is a
 * shared object: its fields and held arrays are read from the shared state and added to the set and to [sharedLawElements].
 */
class ClassLawExpansion(
    private val program: ProgramConversionContext,
    private val owner: FirRegularClassSymbol,
    private val sharedLawFields: MutableSet<FieldEmbedding>? = null,
    private val sharedLawElements: MutableSet<Pair<ElementColumn, TypeEmbedding>>? = null,
    private val initializer: (org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol) -> ExpEmbedding? = { null },
) {
    fun initializedField(symbol: org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol): ExpEmbedding? =
        initializer(symbol.unwrapFakeOverrides())
    private val active = mutableSetOf<FirFunctionSymbol<*>>()

    fun isOwnAccess(access: FirQualifiedAccessExpression): Boolean =
        access.extensionReceiver == null &&
            (access.dispatchReceiver as? FirThisReceiverExpression)?.calleeReference?.symbol?.let { receiver ->
                receiver == owner || active.any { it.getContainingClassSymbol() == receiver }
            } == true

    @OptIn(SymbolInternals::class)
    fun call(symbol: FirCallableSymbol<*>, args: List<ExpEmbedding>): ExpEmbedding {
        check(classLawObserverFailure(symbol) == null) { "Invalid class-law observer reached conversion" }
        val function = classLawObserverBody(symbol)!!
        val signature = with(program) { function.toFunctionSignature() }.signature
        val keys = listOf(SubstitutedArgument.DispatchThis) + function.signatureParameterSymbols.map {
            SubstitutedArgument.ValueParameter(it)
        }
        if (args.size != signature.formalArgs.size || keys.size != signature.formalArgs.size) {
            throw UnsupportedFeatureException(function.source, "Mismatched observer argument arity in class law")
        }
        return RepresentationObserverCall(args, signature.callableType.returnType) { actuals ->
            if (actuals.size != signature.formalArgs.size) {
                throw UnsupportedFeatureException(function.source, "Mismatched observer argument arity in class law")
            }
            check(active.add(function)) { "Recursive class-law observer reached conversion" }
            try {
                val substitutions = keys.zip(actuals.zip(signature.formalArgs).map { (arg, formal) ->
                    ExpWrapper(arg, formal.type)
                }).toMap()
                body(function, substitutions)
            } finally {
                active.remove(function)
            }
        }
    }

    @OptIn(SymbolInternals::class)
    fun body(function: FirFunctionSymbol<*>, substitutions: Map<SubstitutedArgument, ExpEmbedding>): Exp {
        function.fir.rejectCaptureReads(function.source, "a class-law observer")
        val signature = with(program) { function.toFunctionSignature() }
        val resolver = InlineParameterResolver(substitutions, function.name.asString(), signature.returnTarget)
        val context = MethodConverter(
            program, signature.signature, resolver, program.scopeIndexProducer.getFresh(), OwnershipFrame.root(null, emptyList()),
        ).statementCtxt()
        val saved = program.typeResolver.classLawExpansion
        program.typeResolver.classLawExpansion = this
        try {
            val body = if (function.isLaw(program.session)) context.withSpecification { convert(function.fir.body!!) }
            else context.convert(function.fir.body!!)
            val linearizer = PureFunBodyLinearizer(
                function.source, SharedLinearizationState(program.anonVarProducer),
                typeResolver = program.typeResolver, representationLaw = true, sharedLawFields = sharedLawFields,
                sharedLawElements = sharedLawElements,
            )
            body.toLinearizable(function.source).toViperUnusedResult(linearizer)
            return linearizer.constructExpression()
        } finally {
            program.typeResolver.classLawExpansion = saved
        }
    }
}

/**
 * Converts [call], a class law's call of an observer of its own class, through [expansion]: the dispatch receiver,
 * then the arguments in [symbol]'s signature order, each converted in the order the call passes it.
 */
fun StmtConversionContext.convertOwnObserverCall(
    expansion: ClassLawExpansion,
    call: FirFunctionCall,
    symbol: FirFunctionSymbol<*>,
): ExpEmbedding {
    val receiver = operandOf(call, call.dispatchReceiver!!)
    if (call.resolvedArgumentMapping == null) {
        return evaluateOperands(listOf(receiver) + call.contextAndExplicitArguments.map { operandOf(call, it) })
            .around { expansion.call(symbol, it) }
    }
    val passed = call.parameterArguments(symbol)
    return evaluateInOrder(listOf(receiver) + passed.map { (_, argument) -> operandOf(call, argument) }).around { values ->
        val byParameter = passed.map { it.first }.zip(values.drop(1)).toMap()
        expansion.call(symbol, listOf(values.first()) + symbol.signatureParameterSymbols.map { parameter ->
            byParameter[parameter] ?: throw UnsupportedFeatureException(call.source, "Omitted observer argument in class law")
        })
    }
}
