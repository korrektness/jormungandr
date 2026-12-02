/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.viper.ast

private const val JOINED_PATH_COUNT = 64L

/**
 * Whether Silicon should join the branches of a method with this body: its `if`s, taken as independent, give at least
 * [JOINED_PATH_COUNT] paths. Silicon's join fails an internal assertion on some negated conditions, so a body that
 * branches on a negation is verified path by path.
 */
internal fun Stmt.Seqn?.joinsBranches(): Boolean =
    this != null && pathCount() >= JOINED_PATH_COUNT && !branchesOnNegation()

/** The number of paths through this statement when its `if`s are independent, at most [JOINED_PATH_COUNT]. */
private fun Stmt.pathCount(): Long = when (this) {
    is Stmt.Seqn -> stmts.fold(1L) { paths, stmt -> minOf(paths * stmt.pathCount(), JOINED_PATH_COUNT) }
    is Stmt.If -> minOf(then.pathCount() + (els?.pathCount() ?: 1L), JOINED_PATH_COUNT)
    else -> 1L
}

private fun Stmt.branchesOnNegation(): Boolean = when (this) {
    is Stmt.Seqn -> stmts.any { it.branchesOnNegation() }
    is Stmt.If -> cond is Exp.Not || then.branchesOnNegation() || els?.branchesOnNegation() == true
    else -> false
}
