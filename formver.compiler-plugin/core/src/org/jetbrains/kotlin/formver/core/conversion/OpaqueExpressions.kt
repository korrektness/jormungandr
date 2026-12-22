/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirLoop
import org.jetbrains.kotlin.fir.expressions.FirLoopJump
import org.jetbrains.kotlin.fir.expressions.FirReturnExpression
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.common.Failure
import org.jetbrains.kotlin.formver.common.FailureKind
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.OpaqueExpression

/** Recovers only expressions whose lowering accounts for all effects other than the unknown result. */
internal fun StmtConversionContext.opaqueExpression(
    expression: FirExpression,
    rejection: UnsupportedFeatureException,
    effects: List<ExpEmbedding>,
): OpaqueExpression? {
    if (!allowsOpaqueExpression || expression.hasExternalJump()) return null
    val collector = trust
    return OpaqueExpression(effects, embedType(expression), rejection) {
        reportWarning(Failure(FailureKind.UNSUPPORTED_FEATURE, rejection.source,
            KotlinCondition.Translation(rejection.reason.name, rejection.message)))
        collector.recordOpaqueExpression(rejection.message)
    }
}

private fun FirExpression.hasExternalJump(): Boolean {
    val internalTargets = mutableSetOf<FirElement>()
    var found = false
    accept(object : FirVisitorVoid() {
        override fun visitElement(element: FirElement) {
            when (element) {
                is FirLoop, is FirFunction -> internalTargets += element
                is FirReturnExpression -> if (element.target.labeledElement !in internalTargets) found = true
                is FirLoopJump -> if (element.target.labeledElement !in internalTargets) found = true
            }
            if (!found) element.acceptChildren(this)
        }
    })
    return found
}
