/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirReturnExpression
import org.jetbrains.kotlin.fir.expressions.FirStatement
import org.jetbrains.kotlin.fir.expressions.FirVarargArgumentsExpression
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertyAccessorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.common.externalSpecifications
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.expression.AnyComparisonExpression
import org.jetbrains.kotlin.formver.core.embeddings.expression.ArrayIndexOf
import org.jetbrains.kotlin.formver.core.embeddings.expression.Block
import org.jetbrains.kotlin.formver.core.embeddings.expression.Cast
import org.jetbrains.kotlin.formver.core.embeddings.expression.Elvis
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.FieldAccess
import org.jetbrains.kotlin.formver.core.embeddings.expression.FunctionCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.GenericArrayGet
import org.jetbrains.kotlin.formver.core.embeddings.expression.GenericArraySize
import org.jetbrains.kotlin.formver.core.embeddings.expression.If
import org.jetbrains.kotlin.formver.core.embeddings.expression.InhaleInvariants
import org.jetbrains.kotlin.formver.core.embeddings.expression.InjectionBasedExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.Is
import org.jetbrains.kotlin.formver.core.embeddings.expression.LiteralEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.MethodCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.NullLit
import org.jetbrains.kotlin.formver.core.embeddings.expression.OwnerMarkQuery
import org.jetbrains.kotlin.formver.core.embeddings.expression.PrimitiveArrayGet
import org.jetbrains.kotlin.formver.core.embeddings.expression.PrimitiveArraySize
import org.jetbrains.kotlin.formver.core.embeddings.expression.SequentialLogicOperatorEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.Shared
import org.jetbrains.kotlin.formver.core.embeddings.expression.SharingContext
import org.jetbrains.kotlin.formver.core.embeddings.expression.UniqueValAccess
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.WithPosition
import org.jetbrains.kotlin.formver.core.embeddings.expression.subtree
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.injectionOrNull
import org.jetbrains.kotlin.formver.core.isFormverFunctionNamed
import org.jetbrains.kotlin.formver.core.isLemma
import org.jetbrains.kotlin.formver.core.isPure
import org.jetbrains.kotlin.formver.core.linearization.pureToViper
import org.jetbrains.kotlin.formver.core.shouldBeInlined
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.Exp

/** The `changes` call this statement makes, also as the result of a lambda. */
internal fun FirStatement.changesCall(): FirFunctionCall? {
    val call = (this as? FirReturnExpression)?.result ?: this
    val symbol = (call as? FirFunctionCall)?.toResolvedCallableSymbol() as? FirFunctionSymbol<*>
    return if (symbol?.isFormverFunctionNamed("changes") == true) call as FirFunctionCall else null
}

/** An object of static type [type] that a call may change. */
data class ChangedObject(val value: Exp, val type: TypeEmbedding)

/** The shared objects, given over the parameters and read in the entry state, that a function may change. */
data class ChangesClause(val targets: List<ExpEmbedding>) {
    /** The objects, where [parameters] names the variables that stand for the parameters. */
    fun objects(typeResolver: TypeResolver, parameters: Map<SymbolicName, SymbolicName> = emptyMap()): List<ChangedObject> =
        targets.map { ChangedObject(it.pureToViper(toBuiltin = false, typeResolver, variableNames = parameters), it.type) }
}

/** The `changes` clauses of a program's functions, and the callees without a clause that change no existing object. */
class ChangesClauses {
    private val byFunction = mutableMapOf<SymbolicName, ChangesClause>()
    private val changingNothing = mutableSetOf<SymbolicName>()
    private val allocating = mutableSetOf<SymbolicName>()
    private val constructing = mutableSetOf<SymbolicName>()

    /** Whether the program checks the body of a function against its clause. */
    var checked: Boolean = false

    /** Whether the program uses the clause of some function. */
    val used: Boolean
        get() = byFunction.isNotEmpty()

    /** Whether the program assumes that a constructor without a clause has left the shared state as it was. */
    var framesConstruction: Boolean = false

    val targets: List<ExpEmbedding>
        get() = byFunction.values.flatMap { it.targets }

    operator fun get(function: SymbolicName): ChangesClause? = byFunction[function]

    /** Whether a call of [function] is known to change no object that exists before it, although it has no clause. */
    fun changesNothing(function: SymbolicName): Boolean = function in changingNothing

    /** Whether every call of [function] is known to return an object that does not exist before it. */
    fun allocates(function: SymbolicName): Boolean = function in allocating

    /** Whether [function] is a constructor that is known to write only new objects. */
    fun onlyConstructs(function: SymbolicName): Boolean = function in constructing

    /** Records what is known of the called function [name], declared as [symbol]. */
    internal fun recordCallee(name: SymbolicName, symbol: FirFunctionSymbol<*>, session: FirSession) {
        if (name in changingNothing) return
        val allocates = symbol is FirConstructorSymbol || symbol.isArrayFactory()
        if (allocates) allocating += name
        val changesNothing = when (symbol) {
            is FirConstructorSymbol -> symbol.onlyInitializes(session)
            else -> symbol.isLemma(session) || symbol.keepsSharedState() || symbol.isArrayFactory()
        }
        if (changesNothing) changingNothing += name
        if (changesNothing && symbol is FirConstructorSymbol) constructing += name
    }

    /**
     * Records the clause of [symbol], which [calls] in its postconditions state. An unsupported clause gives callers no
     * facts, and is reported where [reported] is set.
     */
    internal fun embed(
        symbol: FirFunctionSymbol<*>, signature: NamedFunctionSignature, calls: List<FirFunctionCall>,
        context: StmtConversionContext, reported: Boolean,
    ) {
        val call = calls.firstOrNull() ?: return
        try {
            if (calls.size > 1) throw UnsupportedFeatureException(calls[1].source, "a second `changes` clause")
            if (!symbol.allowsChangesClause(context.session)) throw UnsupportedFeatureException(call.source,
                "`changes` on a function that is `@Pure`, `@Lemma`, `@Synchronized`, `inline`, overridable or an external specification")
            byFunction[signature.name] = context.changesClause(call, signature)
        } catch (e: UnsupportedFeatureException) {
            if (reported) throw e
        }
    }
}

private fun FirFunctionSymbol<*>.allowsChangesClause(session: FirSession): Boolean {
    if (isPure(session) || isLemma(session)) return false
    if (isSynchronized(session) || shouldBeInlined) return false
    if (session.externalSpecifications?.isModel(this) == true) return false
    return when (this) {
        is FirNamedFunctionSymbol -> isFinal || dispatchReceiverType?.toRegularClassSymbol(session)?.isFinal == true
        is FirPropertyAccessorSymbol -> isSetter
        else -> false
    }
}

private fun StmtConversionContext.changesClause(call: FirFunctionCall, signature: NamedFunctionSignature): ChangesClause {
    val parameters = signature.formalArgs.map { it.name }.toSet()
    val arguments = (call.arguments.singleOrNull() as? FirVarargArgumentsExpression)?.arguments.orEmpty()
    return ChangesClause(arguments.map { argument ->
        val target = withSpecification { argument.accept(StmtConversionVisitor, this) }
        if (!target.namesSharedObject(parameters)) throw UnsupportedFeatureException(argument.source,
            "an argument of `changes` other than a parameter, a receiver, an object that properties of a shared one lead to, or a conditional between these and `null`")
        target
    })
}

/**
 * Whether [this] is one of [parameters], a property of such an object that the function does not own, or a conditional whose branches are
 * such objects or `null`, which names none.
 */
private fun ExpEmbedding.namesSharedObject(parameters: Set<SymbolicName>): Boolean {
    if (type.injectionOrNull != null) return false
    return when (val exp = ignoringCastsAndMetaNodes()) {
        is VariableEmbedding -> exp.name in parameters
        is FieldAccess -> exp.sharedAccess == SharedAccess.COLUMN && exp.receiver.namesSharedObject(parameters)
        is UniqueValAccess -> !exp.receiverOwned && exp.receiver.namesSharedObject(parameters)
        is FunctionCall -> exp.function.callee is FirPropertySymbol && exp.function.formalArgs.none { it.isUnique } &&
            exp.args.singleOrNull()?.namesSharedObject(parameters) == true
        is If -> exp.condition.readsOnlyShared(parameters) &&
            listOf(exp.thenBranch, exp.elseBranch).all { it.namesNoObject() || it.namesSharedObject(parameters) }
        is Block -> exp.exps.singleOrNull()?.namesSharedObject(parameters) == true
        else -> false
    }
}

private fun ExpEmbedding.namesNoObject(): Boolean = when (val exp = ignoringCastsAndMetaNodes()) {
    is NullLit -> true
    is Block -> exp.exps.singleOrNull()?.namesNoObject() == true
    else -> false
}

/**
 * Whether the value of [this] in the state before a call follows from [parameters] and from objects that the function does not own. It accepts
 * the expressions that it lists and no others.
 */
private fun ExpEmbedding.readsOnlyShared(parameters: Set<SymbolicName>): Boolean = subtree().all { exp ->
    when (exp) {
        is VariableEmbedding -> exp.name in parameters
        is FieldAccess -> !exp.receiverOwned
        is UniqueValAccess -> !exp.receiverOwned
        is PrimitiveArrayGet -> !exp.receiverOwned
        is GenericArrayGet -> !exp.receiverOwned
        is ArrayIndexOf -> !exp.receiverOwned
        is FunctionCall -> exp.function.formalArgs.none { it.isUnique }
        is LiteralEmbedding, is InjectionBasedExpEmbedding, is SequentialLogicOperatorEmbedding, is AnyComparisonExpression,
        is Is, is Cast, is InhaleInvariants, is WithPosition, is SharingContext, is Shared, is Block, is If, is Elvis,
        is PrimitiveArraySize, is GenericArraySize, is OwnerMarkQuery -> true
        else -> false
    }
}
