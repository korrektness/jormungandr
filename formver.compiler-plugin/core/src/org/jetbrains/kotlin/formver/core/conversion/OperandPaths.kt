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
import org.jetbrains.kotlin.formver.locality.plugin.whenSubjectInitializer
import org.jetbrains.kotlin.formver.uniqueness.plugin.Path
import org.jetbrains.kotlin.formver.uniqueness.plugin.carriesObject

/** What the uniqueness checker says that [expression], which the program writes, may denote, or `null` where it gives no answer. */
internal fun StmtConversionContext.pathsDenotedBy(expression: FirExpression): List<OwnedPath>? = ownershipFrame.analysis?.let {
    operandPaths(expression, it.denotedPathsOf(expression))
}

/** The [paths] of the uniqueness checker that [expression] may denote, as those of the encoding. A value such as a number denotes none. */
internal fun StmtConversionContext.operandPaths(expression: FirExpression, paths: List<Path>): List<OwnedPath> =
    if (context(checkerContext) { expression.resolvedType.carriesObject() }) paths.mapNotNull(::ownedPathOf) else emptyList()

/**
 * The path of the encoding that stands for [path] of the uniqueness checker in the code being converted, or `null` when it is no
 * path of owned objects: its root has no variable here, or a property on it is not `@Unique`.
 */
internal fun StmtConversionContext.ownedPathOf(path: Path): OwnedPath? =
    path.drop(1).fold(rootValue(path.first())?.ownedPath() ?: return null) { parent, step ->
        parent + ((step as? FirPropertySymbol)?.let { embedProperty(it) }?.ownedStep ?: return null)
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
