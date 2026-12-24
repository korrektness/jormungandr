/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.purity

import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.formver.core.linearization.toConversionPath
import org.jetbrains.kotlin.formver.common.ConversionOwnershipCondition
import org.jetbrains.kotlin.formver.common.ConversionOwnershipPath
import org.jetbrains.kotlin.formver.core.embeddings.expression.FirVariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.PrimitiveFieldAccess
import org.jetbrains.kotlin.formver.core.names.FunctionResultVariableName
import org.jetbrains.kotlin.formver.core.names.ReturnVariableName
import org.jetbrains.kotlin.formver.core.names.sourceSpelling
import org.jetbrains.kotlin.formver.core.conversion.AccessPolicy
import org.jetbrains.kotlin.formver.core.conversion.SharedAccess
import org.jetbrains.kotlin.formver.core.conversion.isElementColumnType
import org.jetbrains.kotlin.formver.core.diagnostics.ErrorCollectionContext
import org.jetbrains.kotlin.formver.core.embeddings.expression.Assert
import org.jetbrains.kotlin.formver.core.embeddings.expression.Refute
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExistsEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.FieldAccess
import org.jetbrains.kotlin.formver.core.embeddings.expression.ForAllEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.FunctionCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.IntArrayContents
import org.jetbrains.kotlin.formver.core.embeddings.expression.PrimitiveArrayGet
import org.jetbrains.kotlin.formver.core.embeddings.expression.ArrayIndexOf
import org.jetbrains.kotlin.formver.core.embeddings.expression.GenericArrayGet
import org.jetbrains.kotlin.formver.core.embeddings.expression.Old
import org.jetbrains.kotlin.formver.core.embeddings.expression.StringBuilderRead
import org.jetbrains.kotlin.formver.core.embeddings.expression.UniqueValAccess
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.While
import org.jetbrains.kotlin.formver.core.embeddings.expression.WithPosition
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.injectionOrNull
import org.jetbrains.kotlin.formver.core.names.DispatchReceiverName
import org.jetbrains.kotlin.formver.viper.SymbolicName

/**
 * Reports the `var` reads, array element and contents reads and `StringBuilder` reads in [this] read-only context (a pure function body or a
 * specification) that no unique predicate covers: a read through a receiver the uniqueness checker does not find
 * `Unique`, and, outside `old`, a read through a path rooted at one of [consumed] or a pure call passing such a path
 * to a `@Unique` parameter.
 *
 * With [allowsShared], a read of a `var` or of an array element that has a column is reported only in three cases: under a quantifier over
 * references, whose range includes objects that some function owns; through a path rooted at one of [consumed], outside
 * `old`; and through a receiver that is neither a variable, the value of a property nor an array element.
 */
fun ExpEmbedding.checkReadOnlyVarReads(
    source: KtSourceElement,
    errors: ErrorCollectionContext,
    consumed: Set<SymbolicName> = emptySet(),
    allowsShared: Boolean = false,
) {
    val nextSource = (this as? WithPosition)?.source ?: source
    fun checkOwnedRead(
        receiver: ExpEmbedding, receiverOwned: Boolean, kind: ConversionOwnershipCondition.ReadKind,
        property: FirPropertySymbol? = null,
    ) {
        val reason = when {
            !receiverOwned -> ConversionOwnershipCondition.ReadReason.NEEDS_UNIQUE_RECEIVER
            receiver.pathRoot()?.name in consumed -> ConversionOwnershipCondition.ReadReason.CONSUMED_ROOT
            else -> return
        }
        errors.reportUnsupportedOwnership(nextSource,
            ConversionOwnershipCondition.Read(kind, reason, receiver.conversionOwnershipPath(), property))
    }
    fun checkElementRead(array: ExpEmbedding, receiverOwned: Boolean, elementType: TypeEmbedding = type) {
        val inColumn = allowsShared && !receiverOwned && elementType.isElementColumnType && array.namesObject()
        if (!inColumn || array.pathRoot()?.name in consumed)
            checkOwnedRead(array, receiverOwned || inColumn, ConversionOwnershipCondition.ReadKind.ARRAY_ELEMENT)
    }
    when {
        this is FieldAccess && allowsShared && sharedAccess == SharedAccess.COLUMN && receiver.namesObject() ->
            if (receiver.pathRoot()?.name in consumed)
                checkOwnedRead(receiver, receiverOwned = true, ConversionOwnershipCondition.ReadKind.VAR_PROPERTY, field.symbol)
        this is FieldAccess && field.accessPolicy == AccessPolicy.BY_RECEIVER_UNIQUENESS ->
            checkOwnedRead(receiver, receiverOwned, ConversionOwnershipCondition.ReadKind.VAR_PROPERTY, field.symbol)
        this is GenericArrayGet -> checkElementRead(array, receiverOwned)
        this is PrimitiveArrayGet -> checkElementRead(array, receiverOwned)
        this is ArrayIndexOf -> checkElementRead(array, receiverOwned, elementType)
        this is IntArrayContents -> checkOwnedRead(array, receiverOwned, ConversionOwnershipCondition.ReadKind.ARRAY_CONTENTS)
        this is StringBuilderRead -> checkOwnedRead(builder, receiverOwned, ConversionOwnershipCondition.ReadKind.STRING_BUILDER)
        this is FunctionCall -> function.formalArgs.zip(args)
            .filter { (param, arg) -> param.isUnique && arg.pathRoot()?.name in consumed }
            .forEach { (_, arg) ->
                errors.reportUnsupportedOwnership(
                    (arg as? WithPosition)?.source ?: nextSource,
                    ConversionOwnershipCondition.ConsumedArgument(checkNotNull(arg.conversionOwnershipPath()), function.symbol),
                )
            }
    }
    val childConsumed = if (this is Old) emptySet() else consumed
    val quantified = (this as? ForAllEmbedding)?.variable ?: (this as? ExistsEmbedding)?.variable
    val childAllowsShared = allowsShared && (quantified == null || quantified.type.injectionOrNull != null)
    children().forEach { it.checkReadOnlyVarReads(nextSource, errors, childConsumed, childAllowsShared) }
}

/** Whether [this] receiver is a variable, the value of a property or an array element, rather than a choice between objects or a call. */
private fun ExpEmbedding.namesObject(): Boolean = when (val exp = ignoringCastsAndMetaNodes()) {
    is VariableEmbedding, is FieldAccess, is PrimitiveFieldAccess, is UniqueValAccess, is GenericArrayGet -> true
    is FunctionCall -> exp.function.callee is FirPropertySymbol
    else -> false
}

/**
 * Applies [checkReadOnlyVarReads] to the loop invariants and verification probe conditions of [this] impure body.
 */
fun ExpEmbedding.checkSpecificationVarReads(source: KtSourceElement, errors: ErrorCollectionContext) {
    preorder(source).forEach { (embedding, embeddingSource) ->
        val specSource = embeddingSource ?: source
        when (embedding) {
            is While -> {
                embedding.invariants.forEach { it.checkReadOnlyVarReads(specSource, errors, allowsShared = true) }
                embedding.variant?.measures?.forEach { it.checkReadOnlyVarReads(specSource, errors) }
            }
            is Assert -> embedding.exp.checkReadOnlyVarReads(specSource, errors, allowsShared = true)
            is Refute -> embedding.exp.checkReadOnlyVarReads(specSource, errors, allowsShared = true)
            else -> {}
        }
    }
}

internal fun ExpEmbedding.conversionOwnershipPath(): ConversionOwnershipPath? = when (val exp = ignoringCastsAndMetaNodes()) {
    is VariableEmbedding -> exp.viewOf?.toConversionPath() ?: ConversionOwnershipPath(ConversionOwnershipPath.Root(
        kind = when (exp.name) {
            DispatchReceiverName -> ConversionOwnershipPath.Kind.DISPATCH_RECEIVER
            is ReturnVariableName, FunctionResultVariableName -> ConversionOwnershipPath.Kind.RESULT
            else -> if (exp.name.sourceSpelling == null) ConversionOwnershipPath.Kind.SYNTHETIC else ConversionOwnershipPath.Kind.LOCAL
        },
        symbol = (exp as? FirVariableEmbedding)?.symbol,
        name = exp.name.sourceSpelling,
    ))
    is FieldAccess -> exp.receiver.conversionOwnershipPath()?.let {
        it.copy(members = it.members + ConversionOwnershipPath.Member(exp.field.symbol, exp.field.name.sourceSpelling))
    }
    is PrimitiveFieldAccess -> exp.inner.conversionOwnershipPath()?.let {
        it.copy(members = it.members + ConversionOwnershipPath.Member(exp.field.symbol, exp.field.name.sourceSpelling))
    }
    is UniqueValAccess -> exp.receiver.conversionOwnershipPath()?.let {
        it.copy(members = it.members + ConversionOwnershipPath.Member(exp.step.symbol, exp.step.name.sourceSpelling))
    }
    else -> null
}

private fun ExpEmbedding.pathRoot(): VariableEmbedding? = when (val exp = ignoringCastsAndMetaNodes()) {
    is VariableEmbedding -> if (exp.viewSource != null) exp.viewOf?.root else exp
    is FieldAccess -> exp.receiver.pathRoot()
    is UniqueValAccess -> exp.receiver.pathRoot()
    else -> null
}
