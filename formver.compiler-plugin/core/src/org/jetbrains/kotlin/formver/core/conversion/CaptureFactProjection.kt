/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import kotlinx.collections.immutable.PersistentSet
import kotlinx.collections.immutable.persistentSetOf
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.linearization.mapSubExps
import org.jetbrains.kotlin.formver.core.linearization.pureToViper
import org.jetbrains.kotlin.formver.core.linearization.subExps
import org.jetbrains.kotlin.formver.core.purity.isPure
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.AccessPredicate
import org.jetbrains.kotlin.formver.viper.ast.BinaryExp
import org.jetbrains.kotlin.formver.viper.ast.Declaration
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.UnaryExp

/** A value path, independent of source positions and the unfoldings needed to read it. */
internal fun Exp.capturePath(): List<SymbolicName>? = when (this) {
    is Exp.WithInfo -> inner.capturePath()
    is Exp.LocalVar -> listOf(name)
    is Exp.FieldAccess -> rcv.capturePath()?.plus(field.name)
    is Exp.Unfolding -> body.capturePath()
    else -> null
}

internal fun Exp.freeVariables(bound: Set<SymbolicName> = emptySet()): Set<SymbolicName> = when (this) {
    is Exp.LocalVar -> setOf(name) - bound
    is Exp.Forall -> (listOf(exp) + triggers.flatMap { it.exps }).flatMapTo(mutableSetOf()) {
        it.freeVariables(bound + variables.map { variable -> variable.name })
    }
    is Exp.Exists -> (listOf(exp) + triggers.flatMap { it.exps }).flatMapTo(mutableSetOf()) {
        it.freeVariables(bound + variables.map { variable -> variable.name })
    }
    is Exp.LetBinding -> varExp.freeVariables(bound) + body.freeVariables(bound + variable.name)
    else -> subExps().flatMapTo(mutableSetOf()) { it.freeVariables(bound) }
}

/** A value's expression structure, independent of source metadata and read permissions. */
internal fun Exp.captureValueKey(): Any = capturePath() ?: when (this) {
    is Exp.WithInfo -> inner.captureValueKey()
    is Exp.Unfolding -> body.captureValueKey()
    is Exp.IntLit -> listOf(javaClass, value)
    is Exp.BoolLit -> listOf(javaClass, value)
    is Exp.NullLit -> javaClass
    is Exp.FieldAccess -> listOf(javaClass, field.name, rcv.captureValueKey())
    is Exp.FuncApp -> listOf(javaClass, functionName, args.map { it.captureValueKey() })
    is Exp.DomainFuncApp -> listOf(javaClass, function.name, typeVarMap, args.map { it.captureValueKey() })
    is Exp.AdtConstructorApp -> listOf(javaClass, constructor.name, typeVarMap, args.map { it.captureValueKey() })
    is Exp.Forall -> listOf(javaClass, variables.map { it.name to it.type }, exp.captureValueKey())
    is Exp.Exists -> listOf(javaClass, variables.map { it.name to it.type }, exp.captureValueKey())
    is Exp.LetBinding -> listOf(javaClass, variable.name, varExp.captureValueKey(), body.captureValueKey())
    is Exp.PredicateAccess -> listOf(javaClass, predicateName, perm, formalArgs.map { it.captureValueKey() })
    is Exp.PredicateInstance -> listOf(javaClass, predicateName, args.map { it.captureValueKey() })
    is Exp.Acc -> listOf(javaClass, perm, field.captureValueKey())
    is AccessPredicate.FieldAccessPredicate -> listOf(javaClass, perm, access.captureValueKey())
    is Exp.EmptySeq -> listOf(javaClass, elementType)
    is Exp.EmptyMultiset -> listOf(javaClass, elementType)
    is Exp.Result -> listOf(javaClass, type)
    is Exp.DecreasesWildcard -> javaClass
    is BinaryExp, is UnaryExp, is Exp.ExplicitSeq, is Exp.ExplicitMultiset, is Exp.SeqLength,
    is Exp.SeqTake, is Exp.SeqDrop, is Exp.SeqIndex, is Exp.SeqUpdate, is Exp.Old, is Exp.LabelledOld, is Exp.Asserting, is Exp.PermissionCheck,
    is Exp.TernaryExp, is Exp.DecreasesTuple -> listOf(javaClass, subExps().map { it.captureValueKey() })
    is Exp.LocalVar -> error("A local variable has a capture path")
}

/** Rewrite free captured values, including substituted inline arguments and enclosing closure reads. */
internal fun Exp.rewriteCaptureValues(replacements: Map<out Any, Exp>): Exp =
    rewriteCaptureValues(replacements, persistentSetOf())

private fun Exp.rewriteCaptureValues(replacements: Map<out Any, Exp>, bound: PersistentSet<SymbolicName>): Exp {
    if (freeVariables().none { it in bound }) replacements[captureValueKey()]?.let { return it }
    fun Exp.rewrite() = rewriteCaptureValues(replacements, bound)
    fun List<Exp.Trigger>.rewriteTriggers(scope: PersistentSet<SymbolicName>) = map { trigger ->
        Exp.Trigger(trigger.exps.map { it.rewriteCaptureValues(replacements, scope) }, trigger.pos, trigger.info)
    }
    fun scopeWith(variables: List<Declaration.LocalVarDecl>) = bound.addAll(variables.map { it.name })
    return when (this) {
        is Exp.Forall -> {
            val scope = scopeWith(variables)
            copy(exp = exp.rewriteCaptureValues(replacements, scope), triggers = triggers.rewriteTriggers(scope))
        }
        is Exp.Exists -> {
            val scope = scopeWith(variables)
            copy(exp = exp.rewriteCaptureValues(replacements, scope), triggers = triggers.rewriteTriggers(scope))
        }
        is Exp.LetBinding -> copy(varExp = varExp.rewrite(),
            body = body.rewriteCaptureValues(replacements, bound.add(variable.name)))
        else -> mapSubExps { it.rewrite() }
    }
}

internal fun Exp.conjuncts(): List<Exp> = when (this) {
    is Exp.WithInfo -> inner.conjuncts()
    is Exp.And -> left.conjuncts() + right.conjuncts()
    is Exp.Not -> when (val negated = arg) {
        is Exp.Or -> Exp.Not(negated.left, pos, info).conjuncts() + Exp.Not(negated.right, pos, info).conjuncts()
        is Exp.Not -> negated.arg.conjuncts()
        else -> listOf(this)
    }
    else -> listOf(this)
}

/** Ownership is supplied by the capture representation rather than copied as a creation fact. */
internal fun Exp.hasOwnershipAssertion(): Boolean = when (this) {
    is Exp.PredicateAccess, is Exp.Acc, is AccessPredicate.FieldAccessPredicate, is Exp.PermissionCheck -> true
    is Exp.Unfolding -> body.hasOwnershipAssertion()
    else -> subExps().any { it.hasOwnershipAssertion() }
}

/**
 * The creation-path facts at the current point, projected onto capture parameters. Each pair maps a captured immutable
 * value, as the enclosing code reads it, to the parameter that stands for it. A fact survives when its free variables
 * are parameters and it reads only stable state. [inherited] supplies further facts that the projection evaluates when
 * it runs.
 */
internal fun StmtConversionContext.creationFactContext(
    immutable: List<Pair<ExpEmbedding, ExpEmbedding>>,
    parameters: Set<SymbolicName>,
    inherited: () -> List<Exp> = { emptyList() },
): () -> List<Exp> {
    val replacements = immutable.flatMap { (argument, param) ->
        listOf(false, true).map { builtin ->
            argument.pureToViper(toBuiltin = builtin, typeResolver).captureValueKey() to
                param.pureToViper(toBuiltin = builtin, typeResolver)
        }
    }.toMap()
    val aliases = creationPathAliases.filterValues { it.isPure(admitsInlinedCalls = true) }.map { (name, value) ->
        listOf(name) to value.pureToViper(toBuiltin = false, typeResolver)
    }.toMap()
    val aliasFacts = immutable.groupBy { (argument, _) ->
        argument.pureToViper(toBuiltin = false, typeResolver).captureValueKey()
    }.values.flatMap { group ->
        group.drop(1).map { (_, param) -> Exp.EqCmp(
            group.first().second.pureToViper(toBuiltin = false, typeResolver),
            param.pureToViper(toBuiltin = false, typeResolver),
        ) }
    }
    val directFacts = creationPathFacts.filter { it.isPure(admitsInlinedCalls = true) }.flatMap {
        it.pureToViper(toBuiltin = true, typeResolver).conjuncts()
    }
    return {
        (directFacts + inherited()).filterNot { it.hasOwnershipAssertion() }.map { fact ->
            var expanded = fact
            repeat(aliases.size) { expanded = expanded.rewriteCaptureValues(aliases) }
            expanded.rewriteCaptureValues(replacements)
        }.filter { fact ->
            fact.freeVariables().all { it in parameters } && !(fact is Exp.BoolLit && fact.value) &&
                fact.isStableCaptureFact(this)
        }.plus(aliasFacts).distinct()
    }
}

/** The facts that hold at one of several creation sites, each site given by its own conjunction of [alternatives]. */
internal fun combineCreationAlternatives(alternatives: List<List<Exp>>): List<Exp> {
    val distinct = alternatives.distinctBy { facts -> facts.mapTo(mutableSetOf()) { it.captureValueKey() } }
    return when (distinct.size) {
        0 -> emptyList()
        1 -> distinct.single()
        else -> listOf(distinct.map { alternative ->
            alternative.fold<Exp, Exp>(Exp.BoolLit(true)) { acc, fact -> Exp.And(acc, fact) }
        }.reduce { left, right -> Exp.Or(left, right) })
    }
}
