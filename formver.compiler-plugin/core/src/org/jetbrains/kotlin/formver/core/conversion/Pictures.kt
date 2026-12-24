/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.declarations.utils.isOverride
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirLiteralExpression
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.expressions.unwrapArgument
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertyAccessorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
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
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.core.domains.FieldMapDomain
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain.Companion.isOf
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.asInfo
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.linearization.mapSubExps
import org.jetbrains.kotlin.formver.core.names.sourceSpelling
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
 * function to which it passes the parameter. [laws] are the class laws of shared objects that a function in [reads]
 * requires of the objects in its pictures.
 */
class Pictures private constructor(
    private val reads: Map<SymbolicName, Map<Int, List<FieldEmbedding>>>,
    private val laws: Map<SymbolicName, List<SharedLaw>> = emptyMap(),
) {
    /** The properties in a picture, which are the same for every object. */
    val fields: List<FieldEmbedding> =
        (reads.values.flatMap { it.values.flatten() } + laws.values.flatten().flatMap { it.fields }).distinctBy { it.columnName }

    /**
     * These pictures, where each function with one of [signatures] requires those of [laws] that read no array elements
     * of the objects in its pictures. A class law, and a function that a law of its own class or one of [laws] expands,
     * requires none, since it says whether a law holds.
     */
    fun requiring(laws: List<SharedLaw>, signatures: Map<SymbolicName, CompleteFunctionSignature>, session: FirSession): Pictures {
        val sharedObservers = laws.mapNotNull { it.symbol }.flatMap { it.lawObservers() }.toSet()
        val overProperties = laws.filter { it.symbol != null && it.held.isEmpty() }
        return Pictures(reads, reads.keys.associateWith { name ->
            val function = signatures.getValue(name).symbol?.unwrapUseSiteSubstitutionOverrides()
            val owner = function?.getContainingClassSymbol() as? FirRegularClassSymbol
            val observers = sharedObservers + owner?.ownClassLaws(session).orEmpty().flatMap { it.lawObservers() }
            if (observers.any { it.unwrapUseSiteSubstitutionOverrides() == function }) emptyList() else overProperties
        })
    }

    /** That the objects in the pictures that [signature] takes satisfy the laws it requires. A failure names the law. */
    fun lawConditions(signature: NamedFunctionSignature, holdsForAll: (SharedLaw, TypeEmbedding) -> Boolean): List<Exp> {
        val pictures = variablesOf(signature)
        return signature.formalArgs.filter { it.name in pictures }.flatMap { parameter ->
            laws[signature.name].orEmpty().filter { holdsForAll(it, parameter.type) }.map { law ->
                val subject = "'${parameter.name.sourceSpelling ?: "this"}' of '${signature.labelName}'"
                val value = parameter.toLocalVarUse()
                Exp.Implies(
                    value isOf law.owner.runtimeType, law.condition.overPicture(value, pictures.getValue(parameter.name)),
                    info = SourceRole.Proof(KotlinCondition.ProofClause.CLASS_LAW, law.symbol!!, subject = subject).asInfo,
                )
            }
        }
    }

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
 * that [callable] takes as owned or as a value has no entry, nor has one that [passedOrDefault] does not find.
 */
internal fun StmtConversionContext.ownedArguments(callable: NonInlineCallable): Map<Int, Boolean> {
    val call = callSite as? FirFunctionCall ?: return emptyMap()
    val callee = call.toResolvedCallableSymbol() as? FirFunctionSymbol<*> ?: return emptyMap()
    if (callable.symbol?.unwrapUseSiteSubstitutionOverrides() != callee.unwrapUseSiteSubstitutionOverrides()) return emptyMap()
    val passed = call.parameterArguments(callee).toMap()
    return ownedArguments(callable, call,
        listOfNotNull(call.boundDispatchReceiver, call.extensionReceiver) + callee.signatureParameterSymbols.map { passedOrDefault(it, passed) })
}

/**
 * The expression in the caller that gives the value of [parameter]: its argument in [passed], a literal default, or what
 * gives the value of the parameter that its default names. `null` for any other default.
 */
@OptIn(SymbolInternals::class)
private fun passedOrDefault(parameter: FirValueParameterSymbol, passed: Map<FirValueParameterSymbol, FirExpression>): FirExpression? =
    passed[parameter] ?: when (val default = parameter.fir.defaultValue) {
        is FirLiteralExpression -> default
        is FirPropertyAccessExpression -> (default.toResolvedCallableSymbol() as? FirValueParameterSymbol)?.let { passedOrDefault(it, passed) }
        else -> null
    }

/** Whether the [arguments] that [access] passes to [callable] are `Unique` before it, by position. A missing argument is `null`. */
internal fun StmtConversionContext.ownedArguments(
    callable: NonInlineCallable, access: FirElement, arguments: List<FirExpression?>,
): Map<Int, Boolean> {
    if (constructionReceiver != null || arguments.size != callable.formalArgs.size) return emptyMap()
    return callable.formalArgs.zip(arguments).withIndex().mapNotNull { (index, operand) ->
        val (formal, argument) = operand
        if (argument == null || formal.isUnique || formal.type.injectionOrNull != null) null
        else index to (argument !is FirLiteralExpression && ownsBefore(access, argument.unwrapArgument()))
    }.toMap()
}

/** Whether a call of [this] function always runs its own body. */
private val FirFunctionSymbol<*>.hasOneBody: Boolean
    get() = when (this) {
        is FirPropertyAccessorSymbol -> propertySymbol.isFinal && !propertySymbol.isOverride
        else -> !isOpenOrOverride
    }

/** [this] condition of a [SharedLaw] as a statement about [subject], whose properties have the values in [picture]. */
private fun Exp.overPicture(subject: Exp, picture: Exp): Exp {
    fun Exp.translated() = overPicture(subject, picture)
    fun List<Exp.Trigger>.translated() = map { trigger -> Exp.Trigger(trigger.exps.map { it.translated() }, trigger.pos, trigger.info) }
    return when {
        this is Exp.DomainFuncApp && function == FieldMapDomain.select ->
            PictureDomain.valueIn(picture, (args.first() as Exp.FieldAccess).field.name, pos)
        this is Exp.LocalVar && name == SharedColumns.lawSubject.name -> subject
        this is Exp.Forall -> copy(triggers = triggers.translated(), exp = exp.translated())
        this is Exp.Exists -> copy(triggers = triggers.translated(), exp = exp.translated())
        else -> mapSubExps { it.translated() }
    }
}
