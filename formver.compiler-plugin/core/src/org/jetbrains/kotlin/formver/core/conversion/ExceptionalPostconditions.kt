/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.declarations.utils.isInline
import org.jetbrains.kotlin.fir.expressions.FirAnonymousFunctionExpression
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirStatement
import org.jetbrains.kotlin.fir.expressions.argument
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.types.FirTypeProjectionWithVariance
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.isMarkedOrFlexiblyNullable
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignatureWithContract
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.isFormverFunctionNamed
import org.jetbrains.kotlin.formver.core.linearization.pureToViper
import org.jetbrains.kotlin.formver.core.purity.checkReadOnlyVarReads
import org.jetbrains.kotlin.formver.core.purity.isPure
import org.jetbrains.kotlin.formver.core.purity.preorder
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.name.ClassId

internal fun StmtConversionContext.embedExceptionalPostconditions(
    declaration: FirFunction,
    signature: NamedFunctionSignatureWithContract,
    target: ReturnTarget,
): Map<FirFunctionCall, ExceptionalPostcondition> {
    val calls = leadingExceptionalPostconditionCalls(declaration.body?.statements.orEmpty())
    if (calls.isEmpty()) return emptyMap()
    if (declaration !is FirNamedFunction || declaration.symbol.isOpenOrOverride || declaration.symbol.isInline) {
        throw UnsupportedFeatureException(calls.first().source, "`exceptionalPostconditions` outside a final, non-inline function")
    }
    val allowsShared = !declaration.symbol.isSynchronized(session)
    val consumed = signature.formalArgs.filter { it.isUnique && !it.isBorrowed }.map { it.name }.toSet()
    return calls.associate { call ->
        val lambda = call.exceptionalPostconditionLambda
            ?: throw UnsupportedFeatureException(call.source, "an exceptional postcondition without a lambda literal")
        val parameter = lambda.valueParameters.single().symbol
        val typeArgument = call.typeArguments.singleOrNull() as? FirTypeProjectionWithVariance
        val exceptionClass = typeArgument?.typeRef?.coneType?.toRegularClassSymbol(session)
            ?: throw UnsupportedFeatureException(call.source, "an exceptional postcondition without a concrete exception class")
        val exception = freshAnonVar(embedType(parameter.resolvedReturnType))
        val (_, context) = createContractConversionContext(declaration.symbol, signature, FirSpecification(), target,
            ownershipFrame.analysis, ReturnVarSubstitutor(parameter, exception))
        val body = checkNotNull(lambda.body)
        val conditions = context.collectInvariants(body)
        for (condition in conditions) {
            condition.requireExceptionalPredicate(exception, body.source)
            body.source?.let { source ->
                checkAfterConversion { condition.checkReadOnlyVarReads(source, this, consumed, allowsShared, typeResolver.pictures) }
            }
            typeResolver.sharedColumns.recordReads(condition)
        }
        call to ExceptionalPostcondition(exceptionClass.classId, exception, conditions, body.source, typeResolver)
    }
}

private fun ExpEmbedding.requireExceptionalPredicate(exception: VariableEmbedding, source: KtSourceElement?) {
    if (!isPure(admitsInlinedCalls = true)) throw UnsupportedFeatureException(source, "an impure exceptional postcondition")
    for ((node, nodeSource) in preorder(source)) {
        if (node is Old && node.inner.preorder().any { (it) -> it is VariableEmbedding && it.name == exception.name }) {
            throw UnsupportedFeatureException(nodeSource, "`old` applied to the exception parameter")
        }
    }
}

class ExceptionalPostcondition internal constructor(
    val exceptionClass: ClassId,
    private val parameter: VariableEmbedding,
    conditions: List<ExpEmbedding>,
    source: KtSourceElement?,
    typeResolver: TypeResolver,
) {
    private val predicates = conditions.map { clause ->
        lazy { clause.pureToViper(toBuiltin = true, typeResolver, (clause as? WithPosition)?.source ?: source) }
    }

    internal fun checks(thrown: VariableEmbedding): List<Assert> = predicates.map { predicate ->
        val condition = ExpWrapper.deferred(buildType { boolean() }) {
            RuntimeTypeDomain.boolInjection.toRef(Exp.LetBinding(parameter.toLocalVarDecl(), thrown.toLocalVarUse(), predicate.value))
        }
        Assert(condition, SourceRole.Proof(KotlinCondition.ProofClause.EXCEPTIONAL_POSTCONDITION),
            needsFoldedOwnership = true)
    }
}

internal fun leadingExceptionalPostconditionCalls(statements: List<FirStatement>): List<FirFunctionCall> {
    if (statements.none { it is FirFunctionCall && it.isExceptionalPostconditionCall() }) return emptyList()
    val start = leadingSpecificationBlocks(statements).count
    return statements.drop(start).takeWhile { it is FirFunctionCall && it.isExceptionalPostconditionCall() }
        .map { it as FirFunctionCall }
}

internal val FirFunctionCall.exceptionalPostconditionLambda
    get() = (argument as? FirAnonymousFunctionExpression)?.anonymousFunction

private fun FirFunctionCall.isExceptionalPostconditionCall(): Boolean =
    (toResolvedCallableSymbol() as? FirFunctionSymbol<*>)
        ?.isFormverFunctionNamed("exceptionalPostconditions") == true

internal fun StmtConversionContext.exactThrownClass(expression: FirExpression): ClassId? {
    val type = expression.resolvedType
    return type.takeUnless { it.isMarkedOrFlexiblyNullable }?.toRegularClassSymbol(session)?.takeIf { it.isFinal }?.classId
}
