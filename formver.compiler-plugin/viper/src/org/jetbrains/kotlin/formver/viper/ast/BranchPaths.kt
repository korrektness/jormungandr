/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.viper.ast

private const val JOINED_PATH_COUNT = 64L

/**
 * Whether Silicon should join the branches of a method with this body: its `if`s, taken as independent, give at least
 * [JOINED_PATH_COUNT] paths.
 */
internal fun Stmt.Seqn?.joinsBranches(): Boolean = this != null && pathCount() >= JOINED_PATH_COUNT

/**
 * This body with the arms of every `if` on a negation exchanged, so that no `if` tests a negation. Silicon's join fails
 * an internal assertion on some negated conditions.
 */
internal fun Stmt.Seqn.withoutNegatedConditions(): Stmt.Seqn = copy(stmts = stmts.map { it.withoutNegatedCondition() })

private fun Stmt.withoutNegatedCondition(): Stmt = when (this) {
    is Stmt.Seqn -> withoutNegatedConditions()
    is Stmt.If -> when (cond) {
        is Exp.Not -> copy(cond = cond.arg, then = els ?: Stmt.Seqn(), els = then).withoutNegatedCondition()
        else -> copy(then = then.withoutNegatedConditions(), els = els?.withoutNegatedConditions())
    }
    else -> this
}

/** The number of paths through this statement when its `if`s are independent, at most [JOINED_PATH_COUNT]. */
private fun Stmt.pathCount(): Long = when (this) {
    is Stmt.Seqn -> stmts.fold(1L) { paths, stmt -> minOf(paths * stmt.pathCount(), JOINED_PATH_COUNT) }
    is Stmt.If -> minOf(then.pathCount() + (els?.pathCount() ?: 1L), JOINED_PATH_COUNT)
    else -> 1L
}
