/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirReceiverParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.linearization.OwnedPath
import org.jetbrains.kotlin.formver.core.linearization.ownedPath
import org.jetbrains.kotlin.formver.facts.whenSubjectInitializer
import org.jetbrains.kotlin.formver.uniqueness.plugin.Path
import org.jetbrains.kotlin.formver.uniqueness.plugin.carriesObject

/** What the uniqueness checker says that [expression], which the program writes, may denote, or `null` where it gives no answer. */
internal fun StmtConversionContext.pathsDenotedBy(expression: FirExpression): List<OwnedPath>? = ownershipFrame.analysis?.let {
    operandPaths(expression, it.denotedPathsOf(expression))
}

/**
 * The [paths] of the uniqueness checker that [expression] may denote, as those of the encoding. A value such as a number denotes
 * none. The result is `null`, as where the checker gives no answer, when the root of one of them has no variable in the code being
 * converted.
 */
internal fun StmtConversionContext.operandPaths(expression: FirExpression, paths: List<Path>): List<OwnedPath>? {
    if (!context(checkerContext) { expression.resolvedType.carriesObject() }) return emptyList()
    return paths.mapNotNull { path -> ownedPathFrom(rootValue(path.first()) ?: return null, path.drop(1)) }
}

/** The path of the encoding that [steps] lead to from [root], or `null` when it is no path of owned objects. */
private fun StmtConversionContext.ownedPathFrom(root: ExpEmbedding, steps: List<FirBasedSymbol<*>>): OwnedPath? =
    steps.fold(root.ownedPath() ?: return null) { parent, step ->
        val property = (step as? FirPropertySymbol)?.takeUnless { it.hasDelegate } ?: return null
        parent + (embedProperty(property).ownedStep ?: return null)
    }

private fun StmtConversionContext.rootValue(root: FirBasedSymbol<*>): ExpEmbedding? {
    val captured = capturedAccess(root)
    return when {
        captured is DetachedVarAccess -> null
        captured != null -> captured.getValue(this)
        root is FirClassSymbol<*> -> resolveDispatchReceiver().takeUnless { root.classKind == ClassKind.OBJECT }
        root is FirReceiverParameterSymbol -> resolveExtensionReceiver(root)
        root is FirValueParameterSymbol -> resolveParameter(root)
        root is FirPropertySymbol && root.isLocal && !root.hasDelegate && root.whenSubjectInitializer == null -> resolveLocal(root)
        else -> null
    }
}
