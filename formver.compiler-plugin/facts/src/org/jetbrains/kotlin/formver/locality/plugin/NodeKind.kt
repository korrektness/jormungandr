/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.locality.plugin

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirLabel
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.declarations.FirDeclarationStatus
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.fir.expressions.impl.FirElseIfTrueCondition
import org.jetbrains.kotlin.fir.expressions.impl.FirUnitExpression
import org.jetbrains.kotlin.fir.references.FirReference
import org.jetbrains.kotlin.fir.types.FirTypeProjection
import org.jetbrains.kotlin.fir.types.FirTypeRef

/** What a node of a body does when the body runs. */
enum class NodeKind {
    /** Runs no code beyond that of its children: it names, wraps or groups them, or yields a value without running code. */
    INERT,

    /** Decides which code runs next. */
    CONTROL,

    /**
     * Calls code, or reads or writes state. The calls that it makes without a call node of their own are those of
     * [implicitlyKeptOperands].
     */
    INVOCATION,

    /** No analysis accounts for what such a node does. */
    UNKNOWN,
}

/** The kind of [this] node. A node of a type that is not listed here is [NodeKind.UNKNOWN]. */
val FirElement.nodeKind: NodeKind
    get() = when (this) {
        is FirJump<*>, is FirLoop, is FirWhenExpression, is FirTryExpression, is FirElvisExpression,
        is FirSafeCallExpression, is FirBooleanOperatorExpression, is FirThrowExpression -> NodeKind.CONTROL

        is FirThisReceiverExpression, is FirSuperReceiverExpression, is FirCallableReferenceAccess -> NodeKind.INERT

        is FirCall, is FirQualifiedAccessExpression, is FirVariableAssignment, is FirComparisonExpression,
        is FirAnonymousObjectExpression -> NodeKind.INVOCATION

        is FirBlock, is FirLiteralExpression, is FirResolvedQualifier, is FirResolvedReifiedParameterReference,
        is FirSmartCastExpression, is FirCheckedSafeCallSubject, is FirDesugaredAssignmentValueReferenceExpression,
        is FirVarargArgumentsExpression, is FirWrappedArgumentExpression, is FirArgumentList,
        is FirFunctionTypeConversionExpression, is FirAnonymousFunctionExpression, is FirWhenBranch, is FirCatch,
        is FirDeclaration, is FirReference, is FirTypeRef, is FirTypeProjection, is FirLabel, is FirDeclarationStatus,
        is FirUnitExpression, is FirElseIfTrueCondition -> NodeKind.INERT

        else -> NodeKind.UNKNOWN
    }
