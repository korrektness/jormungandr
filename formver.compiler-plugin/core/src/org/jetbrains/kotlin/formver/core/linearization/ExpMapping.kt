/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.linearization

import org.jetbrains.kotlin.formver.viper.ast.AccessPredicate
import org.jetbrains.kotlin.formver.viper.ast.BinaryExp
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Stmt
import org.jetbrains.kotlin.formver.viper.ast.UnaryExp

/** [this] with [transform] applied to each of its [subExps]. The triggers of a quantifier are kept. */
internal fun Exp.mapSubExps(transform: (Exp) -> Exp): Exp {
    fun List<Exp>.mapped() = map(transform)
    return when (this) {
        is Exp.WithInfo -> copy(inner = transform(inner))
        is BinaryExp -> mapOperands(transform)
        is Exp.Minus -> copy(arg = transform(arg))
        is Exp.Not -> copy(arg = transform(arg))
        is Exp.MultisetSize -> copy(arg = transform(arg))
        is Exp.Forall -> copy(exp = transform(exp))
        is Exp.Exists -> copy(exp = transform(exp))
        is Exp.FieldAccess -> copy(rcv = transform(rcv))
        is Exp.FuncApp -> copy(args = args.mapped())
        is Exp.DomainFuncApp -> copy(args = args.mapped())
        is Exp.AdtConstructorApp -> copy(args = args.mapped())
        is Exp.ExplicitSeq -> copy(args = args.mapped())
        is Exp.ExplicitMultiset -> copy(args = args.mapped())
        is Exp.SeqLength, is Exp.SeqTake, is Exp.SeqDrop, is Exp.SeqIndex, is Exp.SeqUpdate -> mapSequenceOperands(transform)
        is Exp.Old -> copy(exp = transform(exp))
        is Exp.LabelledOld -> copy(exp = transform(exp))
        is Exp.Asserting -> copy(condition = transform(condition), body = transform(body))
        is Exp.PredicateAccess -> copy(formalArgs = formalArgs.mapped())
        is Exp.PermissionCheck -> copy(access = transform(access) as Exp.PredicateAccess)
        is Exp.Unfolding -> copy(predicateAccess = transform(predicateAccess) as Exp.PredicateAccess, body = transform(body))
        is Exp.Acc -> copy(field = transform(field) as Exp.FieldAccess)
        is AccessPredicate.FieldAccessPredicate -> copy(access = transform(access) as Exp.FieldAccess)
        is Exp.LetBinding -> copy(varExp = transform(varExp), body = transform(body))
        is Exp.TernaryExp -> copy(condExp = transform(condExp), thenExp = transform(thenExp), elseExp = transform(elseExp))
        is Exp.DecreasesTuple -> copy(measures = measures.mapped())
        is Exp.PredicateInstance -> copy(args = args.mapped())
        is Exp.IntLit, is Exp.NullLit, is Exp.BoolLit, is Exp.LocalVar, is Exp.Result, is Exp.EmptySeq,
        is Exp.EmptyMultiset, is Exp.DecreasesWildcard -> this
    }
}

/** [this] with [transform] applied to each expression it and the statements inside it evaluate. */
internal fun Stmt.Seqn.mapExps(transform: (Exp) -> Exp): Stmt.Seqn = copy(stmts = stmts.map { it.mapExps(transform) })

private fun Stmt.mapExps(transform: (Exp) -> Exp): Stmt = when (this) {
    is Stmt.Seqn -> mapExps(transform)
    is Stmt.If -> copy(cond = transform(cond), then = then.mapExps(transform), els = els?.mapExps(transform))
    is Stmt.While -> copy(cond = transform(cond), invariants = invariants.map(transform), body = body.mapExps(transform))
    is Stmt.Label -> copy(invariants = invariants.map(transform))
    is Stmt.LocalVarAssign -> copy(rhs = transform(rhs))
    is Stmt.FieldAssign -> copy(lhs = transform(lhs) as Exp.FieldAccess, rhs = transform(rhs))
    is Stmt.MethodCall -> copy(args = args.map(transform))
    is Stmt.Exhale -> copy(exp = transform(exp))
    is Stmt.Inhale -> copy(exp = transform(exp))
    is Stmt.Assert -> copy(exp = transform(exp))
    is Stmt.Refute -> copy(exp = transform(exp))
    is Stmt.Fold -> copy(acc = transform(acc) as Exp.PredicateAccess)
    is Stmt.Unfold -> copy(acc = transform(acc) as Exp.PredicateAccess)
    is Stmt.New, is Stmt.Goto -> this
}

private fun BinaryExp.mapOperands(transform: (Exp) -> Exp): Exp = when (this) {
    is Exp.Add -> copy(left = transform(left), right = transform(right))
    is Exp.Sub -> copy(left = transform(left), right = transform(right))
    is Exp.Mul -> copy(left = transform(left), right = transform(right))
    is Exp.Div -> copy(left = transform(left), right = transform(right))
    is Exp.Mod -> copy(left = transform(left), right = transform(right))
    is Exp.LtCmp -> copy(left = transform(left), right = transform(right))
    is Exp.LeCmp -> copy(left = transform(left), right = transform(right))
    is Exp.GtCmp -> copy(left = transform(left), right = transform(right))
    is Exp.GeCmp -> copy(left = transform(left), right = transform(right))
    is Exp.EqCmp -> copy(left = transform(left), right = transform(right))
    is Exp.NeCmp -> copy(left = transform(left), right = transform(right))
    is Exp.And -> copy(left = transform(left), right = transform(right))
    is Exp.Or -> copy(left = transform(left), right = transform(right))
    is Exp.Implies -> copy(left = transform(left), right = transform(right))
    is Exp.SeqAppend -> copy(left = transform(left), right = transform(right))
    is Exp.MultisetUnion -> copy(left = transform(left), right = transform(right))
    is Exp.MultisetMinus -> copy(left = transform(left), right = transform(right))
    is Exp.MultisetCount -> copy(left = transform(left), right = transform(right))
    is Exp.SeqContains -> copy(left = transform(left), right = transform(right))
}

private fun Exp.mapSequenceOperands(transform: (Exp) -> Exp): Exp = when (this) {
    is Exp.SeqLength -> copy(seq = transform(seq))
    is Exp.SeqTake -> copy(seq = transform(seq), idx = transform(idx))
    is Exp.SeqDrop -> copy(seq = transform(seq), idx = transform(idx))
    is Exp.SeqIndex -> copy(seq = transform(seq), idx = transform(idx))
    is Exp.SeqUpdate -> copy(seq = transform(seq), idx = transform(idx), elem = transform(elem))
    else -> error("Expected a sequence operation, got $this")
}
