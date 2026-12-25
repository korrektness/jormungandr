/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.linearization

import org.jetbrains.kotlin.formver.core.asPosition
import org.jetbrains.kotlin.formver.core.conversion.ChangedObject
import org.jetbrains.kotlin.formver.core.conversion.ChangesClause
import org.jetbrains.kotlin.formver.core.conversion.keepsSharedState
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineCallable
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.InvocationTarget
import org.jetbrains.kotlin.formver.core.embeddings.types.carriesObject
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Stmt

/**
 * What a call of a function with the `changes` clause [clause] does to the shared state. A call without a clause has
 * been checked by [callChanges], and its caller knows nothing of the columns afterwards unless the call [onlyConstructs].
 */
internal class CallChanges(
    private val ctx: LinearizationContext,
    private val clause: ChangesClause?,
    private val method: NonInlineCallable,
    private val args: List<Exp>,
    /** Whether the callee is a constructor that is known to write only new objects. */
    private val onlyConstructs: Boolean,
    private val passesOwned: Boolean,
    /** Whether the callee takes over or borrows an owned object about which the columns may hold stale values. */
    private val passesStale: Boolean,
) {
    private fun LinearizationContext.changedObjects(clause: ChangesClause): List<ChangedObject> {
        val parameters = method.formalArgs.zip(args).associate { (formal, arg) -> formal.name to saved(arg).name }
        return clause.objects(typeResolver, parameters).map { it.copy(value = saved(it.value)) }
    }

    /**
     * Linearizes the exceptional exit of the call. An owned argument has its values in its predicate and not in the
     * columns there, so the exit knows nothing of the columns when the call passes one.
     */
    fun onException(at: LinearizationContext = ctx, exit: LinearizationContext.() -> Unit) =
        at.withCallEffect(
            when {
                passesOwned || !at.holdsSharedState -> null
                clause != null -> at.changedObjects(clause)
                else -> emptyList<ChangedObject>().takeIf { onlyConstructs }
            }, exit,
        )

    /**
     * Linearizes the call itself by [call], which stores in [result], checks its effect against the clause of the caller, and assumes
     * the clause of the callee.
     */
    fun around(result: Exp, call: LinearizationContext.() -> Unit) {
        framed(call)
        if (ctx.typeResolver.changes.allocates(method.name) || method.callableType.returnsUnique) ctx.assumeNew(result)
    }

    private fun framed(call: LinearizationContext.() -> Unit) {
        if (clause == null) {
            if (!onlyConstructs || passesStale || !ctx.holdsSharedState) return ctx.call()
            ctx.typeResolver.changes.framesConstruction = true
            val assumeUnchanged = ctx.saveUnchangedColumns()
            ctx.call()
            return assumeUnchanged()
        }
        if (!ctx.checksChanges && (passesStale || !ctx.holdsSharedState)) return ctx.call()
        val changed = ctx.changedObjects(clause)
        if (ctx.checksChanges) changed.forEach { (target) ->
            ctx.addStatement {
                val exists = Exp.NeCmp(target, RuntimeTypeDomain.nullValue(pos = source.asPosition), source.asPosition)
                Stmt.If(exists, asBlock { checkChange(target) }, Stmt.Seqn(), source.asPosition)
            }
        }
        val assumeFrame = ctx.saveColumns()
        ctx.call()
        if (!passesStale) assumeFrame(changed)
    }
}

/** The effect of a call of [target] with [args], which have been evaluated to [values] but not yet lent or given up. */
internal fun LinearizationContext.callChanges(
    target: InvocationTarget.Method, args: List<ExpEmbedding>, values: List<Exp>,
): CallChanges {
    val method = target.callable
    val clause = typeResolver.changes[method.name]
    if (clause == null && !target.effect.keepsSharedState && !typeResolver.changes.changesNothing(method.name)) checkUnknownChange()
    val state = foldState
    if (state != null) args.zip(method.formalArgs).forEach { (arg, formal) -> if (state.lendsShared(formal)) assumeOwnedNew(arg) }
    val takesOwned = method.formalArgs.any { it.isUnique && it.type.carriesObject }
    return CallChanges(
        this, clause, method, values,
        onlyConstructs = typeResolver.changes.onlyConstructs(method.name),
        passesOwned = takesOwned || args.any { mayYieldOwned(it) },
        passesStale = takesOwned && sharedOwned,
    )
}
