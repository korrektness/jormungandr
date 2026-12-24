/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.declarations.utils.isOverride
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.expressions.unwrapArgument
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertyAccessorSymbol
import org.jetbrains.kotlin.fir.unwrapUseSiteSubstitutionOverrides
import org.jetbrains.kotlin.formver.common.UnsupportedReason
import org.jetbrains.kotlin.formver.core.boundDispatchReceiver
import org.jetbrains.kotlin.formver.core.domains.PictureDomain
import org.jetbrains.kotlin.formver.core.embeddings.callables.CompleteFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineCallable
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.FieldAccess
import org.jetbrains.kotlin.formver.core.embeddings.expression.FunctionCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.subtree
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.UnitTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.injectionOrNull
import org.jetbrains.kotlin.formver.core.names.PictureName
import org.jetbrains.kotlin.formver.core.purity.checkReadOnlyVarReads
import org.jetbrains.kotlin.formver.core.parameterArguments
import org.jetbrains.kotlin.formver.core.signatureParameterSymbols
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.Domain
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Position

/**
 * The parameters through which the `@Pure` functions of a program read `var` properties of objects that they do not own.
 * For each such parameter the Viper function takes a *picture* of the object, the values of these properties in one
 * state, so its value depends on no state. A call passes the picture that the state of the call gives.
 *
 * [reads] holds, for each function, the properties it reads through the parameter at each position, itself or in a
 * function to which it passes the parameter.
 */
class Pictures private constructor(private val reads: Map<SymbolicName, Map<Int, List<FieldEmbedding>>>) {
    /** The properties in a picture, which are the same for every object. */
    val fields: List<FieldEmbedding> = reads.values.flatMap { it.values.flatten() }.distinctBy { it.columnName }

    private val domain = PictureDomain(fields.map { it.columnName })

    val domains: List<Domain>
        get() = if (fields.isEmpty()) emptyList() else listOf(domain)

    /** The properties that [function] reads through the parameter at each position that has a picture. */
    fun readsOf(function: SymbolicName): Map<Int, List<FieldEmbedding>> = reads[function].orEmpty()

    /** The variables of the pictures that [signature] takes, by the name of the parameter each belongs to. */
    fun variablesOf(signature: NamedFunctionSignature): Map<SymbolicName, Exp.LocalVar> =
        parametersOf(signature).associateWith { Exp.LocalVar(PictureName(it), PictureDomain.pictureType) }

    /** The names of the parameters of [signature] that have a picture. */
    fun parametersOf(signature: NamedFunctionSignature): Set<SymbolicName> =
        readsOf(signature.name).keys.map { signature.formalArgs[it].name }.toSet()

    /** The picture in which each property has the value that [value] gives. */
    fun picture(pos: Position, value: (FieldEmbedding) -> Exp): Exp = domain.of(fields.map(value), pos)

    companion object {
        val NONE = Pictures(emptyMap())

        /** The pictures that the functions with [signatures] take, given the converted [body] of each. */
        fun of(signatures: Collection<CompleteFunctionSignature>, body: (SymbolicName) -> ExpEmbedding?): Pictures {
            val functions = signatures.filter { it.isPure && it.symbol?.hasOneBody == true }.map { signature ->
                val specification = signature.preconditions + signature.postconditions
                PicturedFunction(signature, (specification + listOfNotNull(body(signature.name))).flatMap { it.subtree() })
            }
            val byName = functions.associateBy { it.signature.name }
            do {
                val changed = functions.map { it.addReads(byName) }.any { it }
            } while (changed)
            return Pictures(byName.mapValues { (_, function) -> function.readsByParameter() }.filterValues { it.isNotEmpty() })
        }
    }
}

/** The search for the `var` properties that a function reads in [nodes], its body and contract. */
private class PicturedFunction(val signature: CompleteFunctionSignature, private val nodes: List<ExpEmbedding>) {
    private val reads = sortedMapOf<Int, MutableMap<SymbolicName, FieldEmbedding>>()

    fun readsByParameter(): Map<Int, List<FieldEmbedding>> = reads.mapValues { it.value.values.toList() }

    /** Adds the reads of the function itself and those known of the [functions] it calls, and returns whether one is new. */
    fun addReads(functions: Map<SymbolicName, PicturedFunction>): Boolean = nodes.map { node ->
        when (node) {
            is FieldAccess -> node.sharedAccess == SharedAccess.COLUMN && add(node.receiver, listOf(node.field))
            is FunctionCall -> functions[node.function.name]?.readsByParameter().orEmpty()
                .map { (index, fields) -> add(node.args[index], fields) }.any { it }
            else -> false
        }
    }.any { it }

    private fun add(through: ExpEmbedding, fields: List<FieldEmbedding>): Boolean {
        val variable = through.ignoringCastsAndMetaNodes() as? VariableEmbedding ?: return false
        val index = signature.formalArgs.indexOfFirst { it.name == variable.name && !it.isUnique }
        if (index < 0) return false
        val known = reads.getOrPut(index, ::linkedMapOf)
        return fields.map { known.putIfAbsent(it.columnName, it) == null }.any { it }
    }
}

/** Reports at [source] each read in the [body] of the `@Pure` function with [signature] that neither a predicate nor a picture covers. */
internal fun ProgramConverter.checkPureVarReads(signature: NamedFunctionSignature, body: ExpEmbedding, source: KtSourceElement) {
    val own = typeResolver.pictures.parametersOf(signature)
    body.checkReadOnlyVarReads(source, this, pictures = typeResolver.pictures, ownPictures = own)
    val result = signature.callableType.returnType
    val isValue = result.pretype == UnitTypeEmbedding || result.copy(flags = result.flags.copy(nullable = false)).injectionOrNull != null
    if (own.isNotEmpty() && !isValue) reportUnsupportedFeature(
        source, "a `@Pure` function that reads a `var` of a shared object and returns a reference", UnsupportedReason.KOTLIN_CONSTRUCT,
    )
}

/**
 * Whether the arguments of the current call, which calls [callable], are `Unique` before it, by position. An argument
 * that [callable] takes as owned or as a value has no entry, nor has an omitted one or one that the call site does not tell.
 */
internal fun StmtConversionContext.ownedArguments(callable: NonInlineCallable): Map<Int, Boolean> {
    val call = callSite as? FirFunctionCall ?: return emptyMap()
    val callee = call.toResolvedCallableSymbol() as? FirFunctionSymbol<*> ?: return emptyMap()
    if (callable.symbol?.unwrapUseSiteSubstitutionOverrides() != callee.unwrapUseSiteSubstitutionOverrides()) return emptyMap()
    val passed = call.parameterArguments(callee).toMap()
    return ownedArguments(callable, call,
        listOfNotNull(call.boundDispatchReceiver, call.extensionReceiver) + callee.signatureParameterSymbols.map { passed[it] })
}

/** Whether the [arguments] that [access] passes to [callable] are `Unique` before it, by position. A missing argument is `null`. */
internal fun StmtConversionContext.ownedArguments(
    callable: NonInlineCallable, access: FirElement, arguments: List<FirExpression?>,
): Map<Int, Boolean> {
    if (constructionReceiver != null || arguments.size != callable.formalArgs.size) return emptyMap()
    return callable.formalArgs.zip(arguments).withIndex().mapNotNull { (index, operand) ->
        val (formal, argument) = operand
        if (argument == null || formal.isUnique || formal.type.injectionOrNull != null) null
        else index to ownsBefore(access, argument.unwrapArgument())
    }.toMap()
}

/** Whether a call of [this] function always runs its own body. */
private val FirFunctionSymbol<*>.hasOneBody: Boolean
    get() = when (this) {
        is FirPropertyAccessorSymbol -> propertySymbol.isFinal && !propertySymbol.isOverride
        else -> !isOpenOrOverride
    }
