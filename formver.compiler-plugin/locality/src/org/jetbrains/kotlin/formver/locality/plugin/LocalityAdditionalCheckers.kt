/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.locality.plugin

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.DeclarationCheckers
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirFunctionChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirPropertyChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirValueParameterChecker
import org.jetbrains.kotlin.fir.analysis.checkers.expression.ExpressionCheckers
import org.jetbrains.kotlin.fir.analysis.checkers.expression.FirCallChecker
import org.jetbrains.kotlin.fir.analysis.checkers.expression.FirFunctionCallChecker
import org.jetbrains.kotlin.fir.analysis.checkers.expression.FirPropertyAccessExpressionChecker
import org.jetbrains.kotlin.fir.analysis.checkers.expression.FirQualifiedAccessExpressionChecker
import org.jetbrains.kotlin.fir.analysis.checkers.expression.FirReturnExpressionChecker
import org.jetbrains.kotlin.fir.analysis.checkers.expression.FirThrowExpressionChecker
import org.jetbrains.kotlin.fir.analysis.checkers.expression.FirVariableAssignmentChecker
import org.jetbrains.kotlin.fir.analysis.checkers.type.FirResolvedTypeRefChecker
import org.jetbrains.kotlin.fir.analysis.checkers.type.TypeCheckers
import org.jetbrains.kotlin.fir.analysis.extensions.FirAdditionalCheckersExtension
import org.jetbrains.kotlin.formver.facts.UntrustedDeclarationChecker
import org.jetbrains.kotlin.formver.facts.UntrustedExpressionChecker

internal class LocalityAdditionalCheckers(session: FirSession) : FirAdditionalCheckersExtension(session) {
    companion object {
        fun getFactory(): Factory {
            return Factory { session -> LocalityAdditionalCheckers(session) }
        }
    }

    override val declarationCheckers: DeclarationCheckers = object : DeclarationCheckers() {
        override val propertyCheckers: Set<FirPropertyChecker> =
            setOf(UntrustedDeclarationChecker(PropertyLocalityChecker))

        override val valueParameterCheckers: Set<FirValueParameterChecker> =
            setOf(UntrustedDeclarationChecker(ValueParameterLocalityChecker))

        override val functionCheckers: Set<FirFunctionChecker> =
            setOf(BorrowedPlacementChecker)
    }

    override val expressionCheckers: ExpressionCheckers = object : ExpressionCheckers() {
        override val functionCallCheckers: Set<FirFunctionCallChecker> = setOf(ProofBlockUnusedExpressionChecker)

        override val variableAssignmentCheckers: Set<FirVariableAssignmentChecker> =
            setOf(UntrustedExpressionChecker(AssignmentLocalityChecker))

        override val callCheckers: Set<FirCallChecker> =
            setOf(UntrustedExpressionChecker(CallLocalityChecker))

        override val qualifiedAccessExpressionCheckers: Set<FirQualifiedAccessExpressionChecker> =
            setOf(UntrustedExpressionChecker(QualifiedAccessLocalityChecker))

        override val propertyAccessExpressionCheckers: Set<FirPropertyAccessExpressionChecker> =
            setOf(UntrustedExpressionChecker(PropertyAccessLocalityChecker))

        override val returnExpressionCheckers: Set<FirReturnExpressionChecker> =
            setOf(UntrustedExpressionChecker(ReturnLocalityChecker))

        override val throwExpressionCheckers: Set<FirThrowExpressionChecker> =
            setOf(UntrustedExpressionChecker(ThrowLocalityChecker))
    }

    override val typeCheckers: TypeCheckers = object : TypeCheckers() {
        override val resolvedTypeRefCheckers: Set<FirResolvedTypeRefChecker> =
            setOf(TypeRefLocalityAttributeChecker)
    }
}
