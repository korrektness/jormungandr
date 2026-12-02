/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.viper.ast

import org.jetbrains.kotlin.formver.viper.SymbolicName

private const val JOINED_PATH_COUNT = 64L
private const val MAX_JOIN_SEARCH_DOUBLINGS = 8

/**
 * Whether Silicon should join the branches of a method with this body: its `if`s, taken as independent, give at least
 * [JOINED_PATH_COUNT] paths, and at most [MAX_JOIN_SEARCH_DOUBLINGS] of them have an arm that jumps out of itself from a
 * nested `if` and also reaches its end. Each of those doubles the time Silver takes to find the join points of the method.
 */
internal fun Stmt.Seqn?.joinsBranches(): Boolean =
    this != null && pathCount() >= JOINED_PATH_COUNT && joinSearchDoublings() <= MAX_JOIN_SEARCH_DOUBLINGS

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

private fun Stmt.joinSearchDoublings(): Int = when (this) {
    is Stmt.Seqn -> stmts.sumOf { it.joinSearchDoublings() }
    is Stmt.If -> {
        val arms = listOfNotNull(then, els)
        arms.sumOf { it.joinSearchDoublings() } + if (arms.any { it.jumpsOutAndReachesEnd() }) 1 else 0
    }
    else -> 0
}

private fun Stmt.Seqn.jumpsOutAndReachesEnd(): Boolean {
    val leaves = leaves()
    if (leaves.lastOrNull() is Stmt.Goto) return false
    val nestedTargets = leaves.filterIsInstance<Stmt.If>().flatMap { it.jumpTargets() }
    return nestedTargets.any { it !in labels() }
}

private fun Stmt.Seqn.leaves(): List<Stmt> = stmts.flatMap { if (it is Stmt.Seqn) it.leaves() else listOf(it) }

private fun Stmt.jumpTargets(): List<SymbolicName> = when (this) {
    is Stmt.Seqn -> stmts.flatMap { it.jumpTargets() }
    is Stmt.If -> then.jumpTargets() + els?.jumpTargets().orEmpty()
    is Stmt.Goto -> listOf(name)
    else -> listOf()
}

private fun Stmt.labels(): List<SymbolicName> = when (this) {
    is Stmt.Seqn -> stmts.flatMap { it.labels() }
    is Stmt.If -> then.labels() + els?.labels().orEmpty()
    is Stmt.Label -> listOf(name)
    else -> listOf()
}
