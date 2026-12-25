/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.hasAnnotation
import org.jetbrains.kotlin.fir.declarations.utils.isInline
import org.jetbrains.kotlin.fir.expressions.FirAnonymousFunctionExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.unwrapArgument
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.core.embeddings.expression.Block
import org.jetbrains.kotlin.formver.core.embeddings.expression.CheckSharedLaws
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.NonDeterministically
import org.jetbrains.kotlin.formver.core.embeddings.expression.UnitLit
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.Name

private val onlyRunsArgumentId = ClassId(formverPluginPackage, Name.identifier("OnlyRunsArgument"))

/** Whether `@OnlyRunsArgument` marks [this]. */
fun FirFunctionSymbol<*>.onlyRunsArgument(session: FirSession): Boolean = hasAnnotation(onlyRunsArgumentId, session)

/**
 * Converts a call of a function marked `@OnlyRunsArgument` with a lambda literal: the lambda's body runs once or not at
 * all, and nothing else changes on normal return. `null` for any other call, and for a function that this compilation does not check.
 */
internal fun StmtConversionContext.convertCallThatOnlyRunsArgument(call: FirFunctionCall, symbol: FirFunctionSymbol<*>): ExpEmbedding? {
    if (symbol.origin != FirDeclarationOrigin.Source || symbol.isInline || !symbol.onlyRunsArgument(session)) return null
    val argument = call.arguments.singleOrNull()?.unwrapArgument() as? FirAnonymousFunctionExpression ?: return null
    val lambda = convertLambda(argument.anonymousFunction, runsInPlace = true)
    return Block {
        add(lambda)
        add(CheckSharedLaws)
        add(NonDeterministically(withCallSite(call) { lambda.insertCall(emptyList(), this) }))
        if (mayThrow()) add(NonDeterministically(exceptionalExit(KotlinCondition.ExceptionSource.UNSPECIFIED_CALL, Effect.Unknown, symbol)))
        else add(CheckSharedLaws)
        add(UnitLit)
    }
}
