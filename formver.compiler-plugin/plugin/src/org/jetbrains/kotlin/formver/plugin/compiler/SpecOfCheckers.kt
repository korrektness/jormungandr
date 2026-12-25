/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.formver.common.Failure
import org.jetbrains.kotlin.formver.common.FailureKind
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.SpecOfRule
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.common.reportFailure
import org.jetbrains.kotlin.formver.common.reportTranslation
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirNamedFunctionChecker
import org.jetbrains.kotlin.fir.analysis.checkers.expression.FirFunctionCallChecker
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.getAnnotationByClassId
import org.jetbrains.kotlin.formver.common.externalFunctionId
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.isUnit
import org.jetbrains.kotlin.formver.core.conversion.functionsDeclaredBeside
import org.jetbrains.kotlin.formver.readonly.plugin.isPure
import org.jetbrains.kotlin.formver.core.conversion.leadingSpecificationBlocks
import org.jetbrains.kotlin.formver.core.conversion.ownSpecification
import org.jetbrains.kotlin.formver.core.conversion.postconditionsResultType
import org.jetbrains.kotlin.formver.core.conversion.specificationResultMatches
import org.jetbrains.kotlin.formver.core.conversion.specOfSiblings
import org.jetbrains.kotlin.formver.core.conversion.specOfTargetName
import org.jetbrains.kotlin.formver.core.conversion.specOfPropertyTargets
import org.jetbrains.kotlin.formver.core.conversion.specOfTargets
import org.jetbrains.kotlin.formver.core.diagnostics.ConversionErrors
import org.jetbrains.kotlin.formver.core.isBorrowed
import org.jetbrains.kotlin.formver.core.isUnique

/** Reports a `@SpecOf` function that fails one of the checks below. */
class SpecOfDeclarationChecker(private val session: FirSession) : FirNamedFunctionChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirNamedFunction) {
        val symbol = declaration.symbol
        val name = symbol.specOfTargetName(session) ?: return
        val violation = try {
            violation(declaration, name)
        } catch (error: UnsupportedFeatureException) {
            return reporter.reportTranslation(error.source, ConversionErrors.UNSUPPORTED_FEATURE, error.message, error.reason.name)
        }
        violation?.let { reporter.reportFailure(Failure(FailureKind.INVALID_SPEC_OF, declaration.source, it)) }
    }

    context(context: CheckerContext)
    private fun violation(declaration: FirNamedFunction, name: String): KotlinCondition.SpecOf? {
        val symbol = declaration.symbol
        symbol.specOfPropertyTargets(session).singleOrNull()?.let { return propertyTargetViolation(declaration, it) }
        if (symbol.receiverParameterSymbol != null &&
            symbol.specOfTargets(session).none { it.getAnnotationByClassId(externalFunctionId, session) != null }) {
            return KotlinCondition.SpecOf(SpecOfRule.EXTENSION_RECEIVER)
        }
        if (!declaration.returnTypeRef.coneType.isUnit) return KotlinCondition.SpecOf(SpecOfRule.RETURN_TYPE)
        if (symbol.functionsDeclaredBeside(session).none { it.name.asString() == name }) {
            return KotlinCondition.SpecOf(SpecOfRule.MISSING_MEMBER, name)
        }
        val target = symbol.specOfTargets(session).singleOrNull()
            ?: return KotlinCondition.SpecOf(SpecOfRule.OVERLOAD, name)
        return targetViolation(declaration, target)
    }

    context(context: CheckerContext)
    @OptIn(SymbolInternals::class)
    private fun targetViolation(declaration: FirNamedFunction, target: FirNamedFunctionSymbol): KotlinCondition.SpecOf? {
        val symbol = declaration.symbol
        val name = target.name.asString()
        if (target.specOfSiblings(session).size > 1) return KotlinCondition.SpecOf(SpecOfRule.MULTIPLE_SPECIFICATIONS, name)
        if (target.fir.ownSpecification() != null) return KotlinCondition.SpecOf(SpecOfRule.OWN_SPECIFICATION)
        val ownershipMatches = symbol.valueParameterSymbols.zip(target.valueParameterSymbols).all { (own, theirs) ->
            own.isUnique() == theirs.isUnique() && own.isBorrowed() == theirs.isBorrowed()
        }
        if (!ownershipMatches) return KotlinCondition.SpecOf(SpecOfRule.PARAMETER_OWNERSHIP)
        return bodyViolation(declaration, target)
    }

    private fun propertyTargetViolation(declaration: FirNamedFunction, target: FirPropertySymbol): KotlinCondition.SpecOf? {
        if (!declaration.returnTypeRef.coneType.isUnit) return KotlinCondition.SpecOf(SpecOfRule.RETURN_TYPE)
        val name = target.name.asString()
        if (target.specOfSiblings(session).size > 1) return KotlinCondition.SpecOf(SpecOfRule.MULTIPLE_SPECIFICATIONS, name)
        return bodyViolation(declaration, target)
    }

    private fun bodyViolation(declaration: FirNamedFunction, target: FirCallableSymbol<*>): KotlinCondition.SpecOf? {
        val statements = declaration.body?.statements.orEmpty()
        val blocks = leadingSpecificationBlocks(statements)
        if (statements.size != blocks.count) return KotlinCondition.SpecOf(SpecOfRule.BODY_SHAPE)
        if (blocks.throwsOnlyIf != null && (target is FirPropertySymbol || target.isPure(session))) {
            return KotlinCondition.SpecOf(SpecOfRule.THROWS_ONLY_IF_TARGET)
        }
        val resultType = declaration.body?.postconditionsResultType() ?: return null
        if (!declaration.symbol.specificationResultMatches(resultType, target, session)) {
            return KotlinCondition.SpecOf(SpecOfRule.POSTCONDITIONS_TYPE)
        }
        return null
    }
}

/** Reports a call to a `@SpecOf` function. */
class SpecOfCallChecker(private val session: FirSession) : FirFunctionCallChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(expression: FirFunctionCall) {
        val callee = expression.toResolvedCallableSymbol() as? FirNamedFunctionSymbol ?: return
        if (callee.specOfTargetName(session) == null) return
        reporter.reportFailure(Failure(FailureKind.INVALID_SPEC_OF, expression.source,
            KotlinCondition.SpecOf(SpecOfRule.CALL)))
    }
}
