/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.DeclarationCheckers
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirBasicDeclarationChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirCallableDeclarationChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirClassChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirClassLikeChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirFunctionChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirPropertyChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirValueParameterChecker
import org.jetbrains.kotlin.fir.analysis.checkers.expression.ExpressionCheckers
import org.jetbrains.kotlin.fir.analysis.checkers.expression.FirCallChecker
import org.jetbrains.kotlin.fir.analysis.checkers.expression.FirFunctionCallChecker
import org.jetbrains.kotlin.fir.analysis.checkers.expression.FirQualifiedAccessExpressionChecker
import org.jetbrains.kotlin.fir.analysis.checkers.expression.FirReturnExpressionChecker
import org.jetbrains.kotlin.fir.analysis.checkers.expression.FirThrowExpressionChecker
import org.jetbrains.kotlin.fir.analysis.checkers.expression.FirVariableAssignmentChecker
import org.jetbrains.kotlin.fir.analysis.checkers.type.FirResolvedTypeRefChecker
import org.jetbrains.kotlin.fir.analysis.checkers.type.TypeCheckers
import org.jetbrains.kotlin.fir.analysis.extensions.FirAdditionalCheckersExtension
import org.jetbrains.kotlin.formver.locality.plugin.DispatchReceiverAnnotationPlacementChecker
import org.jetbrains.kotlin.formver.locality.plugin.UntrustedDeclarationChecker
import org.jetbrains.kotlin.formver.locality.plugin.UntrustedExpressionChecker
import org.jetbrains.kotlin.formver.locality.plugin.defaultUniquenessAnnotationId
import org.jetbrains.kotlin.formver.uniqueness.plugin.UniquenessErrors.INVALID_UNIQUENESS_TYPE_TARGET

class UniquenessAdditionalCheckers(session: FirSession) : FirAdditionalCheckersExtension(session) {
    companion object {
        fun getFactory(): Factory {
            return Factory { session -> UniquenessAdditionalCheckers(session) }
        }
    }

    override val declarationCheckers: DeclarationCheckers = object : DeclarationCheckers() {
        override val basicDeclarationCheckers: Set<FirBasicDeclarationChecker> =
            setOf(
                UntrustedDeclarationChecker(EffectiveUniquenessChecker),
                UntrustedDeclarationChecker(HeldArrayChecker),
                UntrustedDeclarationChecker(InitializerEscapeUniquenessConsistencyChecker),
                UntrustedDeclarationChecker(InitializerUseAfterMoveChecker),
            )

        override val callableDeclarationCheckers: Set<FirCallableDeclarationChecker> =
            setOf(
                WrittenMemberOwnershipChecker,
                ActualOwnershipChecker,
                DeclaredTypeUniquenessChecker,
                ImmutableDeclarationChecker,
            )

        override val propertyCheckers: Set<FirPropertyChecker> =
            setOf(UntrustedDeclarationChecker(PropertyUniquenessChecker), UntrustedDeclarationChecker(PropertyImmutabilityChecker))

        override val functionCheckers: Set<FirFunctionChecker> =
            setOf(
                UntrustedDeclarationChecker(DefaultArgumentUniquenessCollisionChecker),
                UntrustedDeclarationChecker(FunctionCaptureUniquenessChecker),
                UntrustedDeclarationChecker(FunctionEscapeUniquenessConsistencyChecker),
                UntrustedDeclarationChecker(FunctionExitUniquenessConsistencyChecker),
                UntrustedDeclarationChecker(FunctionUseAfterMoveChecker),
                UntrustedDeclarationChecker(BorrowedViewEscapeChecker),
                PureFunctionResultChecker,
                DispatchReceiverAnnotationPlacementChecker(defaultUniquenessAnnotationId, INVALID_UNIQUENESS_TYPE_TARGET),
            )

        override val classCheckers: Set<FirClassChecker> = setOf(MemberOwnershipChecker)

        override val classLikeCheckers: Set<FirClassLikeChecker> = setOf(ActualMemberOwnershipChecker)

        override val valueParameterCheckers: Set<FirValueParameterChecker> =
            setOf(UntrustedDeclarationChecker(ValueParameterUniquenessChecker), UntrustedDeclarationChecker(ValueParameterImmutabilityChecker))
    }

    override val expressionCheckers: ExpressionCheckers = object : ExpressionCheckers() {
        override val variableAssignmentCheckers: Set<FirVariableAssignmentChecker> =
            setOf(
                UntrustedExpressionChecker(AssignmentUniquenessChecker),
                UntrustedExpressionChecker(AssignmentImmutabilityChecker),
                UntrustedExpressionChecker(SetterArgumentUniquenessCollisionChecker),
            )

        override val callCheckers: Set<FirCallChecker> =
            setOf(
                UntrustedExpressionChecker(CallUniquenessChecker),
                UntrustedExpressionChecker(CallImmutabilityChecker),
                UntrustedExpressionChecker(CallArgumentUniquenessCollisionChecker),
            )

        override val functionCallCheckers: Set<FirFunctionCallChecker> =
            setOf(UniquePredPlacementChecker)

        override val qualifiedAccessExpressionCheckers: Set<FirQualifiedAccessExpressionChecker> =
            setOf(
                UntrustedExpressionChecker(QualifiedAccessUniquenessChecker),
                UntrustedExpressionChecker(QualifiedAccessImmutabilityChecker),
                UntrustedExpressionChecker(QualifiedAccessArgumentUniquenessCollisionChecker),
            )

        override val returnExpressionCheckers: Set<FirReturnExpressionChecker> =
            setOf(UntrustedExpressionChecker(ReturnUniquenessChecker), UntrustedExpressionChecker(ReturnImmutabilityChecker))

        override val throwExpressionCheckers: Set<FirThrowExpressionChecker> =
            setOf(UntrustedExpressionChecker(ThrowUniquenessChecker))
    }

    override val typeCheckers: TypeCheckers = object : TypeCheckers() {
        override val resolvedTypeRefCheckers: Set<FirResolvedTypeRefChecker> =
            setOf(TypeRefUniquenessAttributeChecker, TypeRefImmutabilityAttributeChecker)
    }
}
