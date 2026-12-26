/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.FirPropertyAccessor
import org.jetbrains.kotlin.fir.declarations.utils.isConst
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirWrappedDelegateExpression
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertyAccessorSymbol
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.embeddings.callables.FunctionSignatureImpl
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignatureImpl
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.expression.BooleanLit
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.FunctionExp
import org.jetbrains.kotlin.formver.core.embeddings.expression.toBlock
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.names.CallableScope
import org.jetbrains.kotlin.formver.core.names.ClassKotlinName
import org.jetbrains.kotlin.formver.core.names.ClassScope
import org.jetbrains.kotlin.formver.core.names.PretypeName
import org.jetbrains.kotlin.formver.core.names.ScopedName
import org.jetbrains.kotlin.formver.core.names.embedName
import org.jetbrains.kotlin.formver.locality.plugin.InitializationCode
import org.jetbrains.kotlin.formver.locality.plugin.InitializationKind
import org.jetbrains.kotlin.formver.locality.plugin.initializationCode
import org.jetbrains.kotlin.formver.uniqueness.plugin.FunctionUniquenessAnalysis
import org.jetbrains.kotlin.formver.uniqueness.plugin.uniquenessFacts
import org.jetbrains.kotlin.name.FqName

/**
 * The initialization code of this top-level property that has something to verify. The compiler evaluates the initializer
 * of a `const` property, so it runs nothing.
 */
val FirProperty.checkedInitialization: List<InitializationCode>
    get() = if (isConst) emptyList() else initializationCode.filter { (it.code as? FirExpression)?.isInert != true }

/**
 * Registers the [checkedInitialization] of the top-level [property] as a method of its own, which states nothing about
 * the property. The specified lambdas of the property are named in [scopeName]. A `provideDelegate` call is unsupported.
 */
fun ProgramConverter.registerTopLevelInitializer(property: FirProperty, scopeName: ScopedName) {
    val getter = property.getter
        ?: throw UnsupportedFeatureException(property.source, "initialization of a top-level property without a getter")
    val analysis = context(checkerContext) { session.uniquenessFacts.initializationAnalysis(property, owner = null) }
    localCaptures.prepare(property)
    lambdaRegistry.prepare(with(this) { SpecifiedLambda.collect(property, scopeName) })
    registerMethod(getter, { analysis == null }, isBody = false) { topLevelInitializerMethod(property, getter, analysis) }
}

private fun ProgramConverter.topLevelInitializerMethod(
    property: FirProperty, getter: FirPropertyAccessor, analysis: FunctionUniquenessAnalysis?,
): LambdaValueMethod {
    val signature = with(this) { getter.symbol.initializerSignature(property) }
    val context = createBodyConversionContext(getter.symbol, signature, analysis, bodyScope, labelName = property.name.asString())
    val steps = property.checkedInitialization.map { piece ->
        context.withExceptionEscape(signature.signature.exceptionEscape(property.symbol)) { initializationStep(property, piece) }
    }
    val body = FunctionExp(signature.signature, steps.toBlock(), checkNotNull(signature.returnTarget.label))
    return LambdaValueMethod(signature.signature, signature.returnTarget, ConvertedMethodBody(body, signature.returnTarget, property.source))
}

context(converter: ProgramConverter)
private fun StmtConversionContext.initializationStep(property: FirProperty, piece: InitializationCode): ExpEmbedding =
    when (piece.kind) {
        InitializationKind.PROPERTY_INITIALIZER -> converter.executionAudit.body(property.symbol, piece.code) {
            convertExpecting(piece.code as FirExpression, property.returnTypeRef.coneType)
        }
        InitializationKind.PROPERTY_DELEGATE -> {
            if (piece.code is FirWrappedDelegateExpression) throw UnsupportedFeatureException(
                piece.code.source, "`provideDelegate` call of a top-level property",
            )
            converter.executionAudit.body(property.symbol, piece.code) { convert(piece.code as FirExpression) }
        }
        InitializationKind.INTERFACE_DELEGATE, InitializationKind.INIT_BLOCK, InitializationKind.CONSTRUCTOR_DELEGATION,
        InitializationKind.CONSTRUCTOR_BODY, InitializationKind.DEFAULT_VALUE, InitializationKind.ENUM_ENTRY,
        InitializationKind.UNKNOWN -> error("The property ${property.name} has initialization code of the kind ${piece.kind}.")
    }

context(converter: ProgramConversionContext)
private fun FirPropertyAccessorSymbol.initializerSignature(property: FirProperty): SignatureWithTarget<NonInlineFunctionSignature> {
    val owner = embedName(converter)
    val name = ScopedName(
        ClassScope(CallableScope(owner.scope, owner.name), ClassKotlinName(FqName("Initializer"))), PretypeName(property.name.asString()),
    )
    val declared = toFunctionSignature().toNamedSignature(name).signature
    val target = converter.returnTargetProducer.getFresh(buildType { unit() })
    val method = FunctionSignatureImpl(
        declared.callableType, declared.dispatchReceiver, declared.extensionReceiver, declared.params, target.variable, isPure = false,
    )
    val checked = converter.config.exceptionFreeByDefault
    return SignatureWithTarget(NamedFunctionSignatureImpl(method, name, null), target).toNonInlineSignature(null)
        .toCompleteSignature(property.source) {}
        .let { it.copy(signature = it.signature.copy(throwsOnlyIf = BooleanLit(false).takeIf { checked }, exceptionFree = checked)) }
}
