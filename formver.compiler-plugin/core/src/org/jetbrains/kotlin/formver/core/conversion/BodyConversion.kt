/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.symbols.impl.*
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.core.embeddings.FunctionBodyEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.callables.CompleteFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignatureWithContract
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.linearization.*
import org.jetbrains.kotlin.formver.viper.ast.Exp

/** Converts the body of [declaration], preceded by [entry]. */
fun StmtConversionContext.convertImpureBody(
    declaration: FirFunction,
    signature: NamedFunctionSignatureWithContract,
    returnTarget: ReturnTarget,
    entry: List<ExpEmbedding> = emptyList(),
): ConvertedMethodBody? {
    val firBody = declaration.body ?: return null
    val body = executionAudit.body(declaration.symbol, firBody) {
        val exceptional = embedExceptionalPostconditions(declaration, signature, returnTarget)
        withExceptionalPostconditions(exceptional) {
            if (entry.isEmpty()) convert(firBody) else (entry + convert(firBody)).toBlock()
        }
    }
    val returnLabel = returnTarget.label ?: throw SnaktInternalException(
        declaration.source, "Return target label not found for method ${declaration.symbol}"
    )
    val bodyExp = FunctionExp(signature, body, returnLabel)
    return ConvertedMethodBody(bodyExp, returnTarget, firBody.source)
}

fun StmtConversionContext.convertPureBody(declaration: FirFunction): ExpEmbedding {
    val firBody = declaration.body ?: throw UnsupportedFeatureException(declaration.source, "`@Pure` on an abstract member of a class")
    return executionAudit.body(declaration.symbol, firBody) { convert(firBody) }
}

fun ProgramConversionContext.linearizeImpureBody(
    source: KtSourceElement?,
    converted: ConvertedMethodBody,
    tracksOwnership: Boolean,
    termination: MethodTermination? = null,
): FunctionBodyEmbedding {
    val seqnBuilder = SeqnBuilder(source)
    val foldState = if (tracksOwnership) FoldState(typeResolver) else null
    val bodyExp = converted.bodyExp
    val postconditions = bodyExp.signature?.postconditions.orEmpty().filter { it.userPostconditionRole != null }
    val returnSites = if (postconditions.isEmpty()) null else ReturnSites.of(bodyExp.body, bodyExp.returnLabel,
        converted.bodySource ?: source) { freshAnonBuiltinVar(buildType { int() }).name }
    val entry = Linearizer(SharedLinearizationState(anonVarProducer, returnSites, termination), seqnBuilder, source, typeResolver, foldState)
    val allowedChanges = bodyExp.signature?.let { typeResolver.changes[it.name] }?.objects(typeResolver)?.map { entry.saved(it.value) }
    if (allowedChanges != null) typeResolver.changes.checked = true
    val linearizer = entry.copy(allowedChanges = allowedChanges)
    returnSites?.declare(linearizer)
    bodyExp.toLinearizable(source).toViperUnusedResult(linearizer)
    // note: we must guarantee somewhere that returned value is Unit
    // as we may not encounter any `return` statement in the body
    converted.returnTarget.variable.withIsUnitInvariantIfUnit()
        .toLinearizable(source).toViperUnusedResult(linearizer)
    converted.exitChecks.forEach { it.toLinearizable(source).toViperUnusedResult(linearizer) }
    linearizer.checkSharedLaws()
    bodyExp.signature?.takeUnless { it.callableType.returnsUnique }?.let { linearizer.publish(it.returns.toLocalVarUse(), it.returns.type) }
    returnSites?.assertPostconditions(postconditions, typeResolver, linearizer)
    return FunctionBodyEmbedding(seqnBuilder.block, returnSites)
}

fun ProgramConversionContext.linearizePureBody(
    signature: CompleteFunctionSignature,
    body: ExpEmbedding,
): Exp {
    val source = signature.declarationSource
    val pureFunBodyLinearizer = PureFunBodyLinearizer(
        source,
        SharedLinearizationState(anonVarProducer),
        SsaConverter(source),
        typeResolver,
        parameterPictures = typeResolver.pictures.variablesOf(signature),
        fixedLocals = if (typeResolver.pictures.parametersOf(signature).isEmpty()) emptySet() else body.fixedLocals().keys,
    )
    body.toLinearizable(source).toViperUnusedResult(pureFunBodyLinearizer)
    return pureFunBodyLinearizer.constructExpression()
}
