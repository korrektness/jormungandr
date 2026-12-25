/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.purity

import org.jetbrains.kotlin.formver.common.UnsupportedReason
import org.jetbrains.kotlin.formver.core.embeddings.expression.OwnerMarkQuery
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.formver.core.embeddings.expression.RepresentationObserverCall
import org.jetbrains.kotlin.formver.core.linearization.toConversionPath
import org.jetbrains.kotlin.formver.common.ConversionOwnershipCondition
import org.jetbrains.kotlin.formver.common.ConversionOwnershipPath
import org.jetbrains.kotlin.formver.core.embeddings.expression.FirVariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.PrimitiveFieldAccess
import org.jetbrains.kotlin.formver.core.names.FunctionResultVariableName
import org.jetbrains.kotlin.formver.core.names.ReturnVariableName
import org.jetbrains.kotlin.formver.core.names.sourceSpelling
import org.jetbrains.kotlin.formver.core.conversion.AccessPolicy
import org.jetbrains.kotlin.formver.core.conversion.PicturedObjects
import org.jetbrains.kotlin.formver.core.conversion.Pictures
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
import org.jetbrains.kotlin.formver.core.embeddings.expression.NullLit
import org.jetbrains.kotlin.formver.core.embeddings.expression.Old
import org.jetbrains.kotlin.formver.core.embeddings.expression.subtree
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
 * With [allowsShared], a read of a `var` or of an array element that has a column is reported only in three cases: through
 * a variable that a quantifier binds, whose range includes objects that some function owns; through a path rooted at one
 * of [consumed], outside `old`; and through a receiver that is neither a variable, the value of a property nor an array
 * element. A read of a `var` or of an element of a held array of an object in [reached] is allowed too.
 *
 * A call of a `@Pure` function that takes a picture according to [pictures] reads `var` properties of the argument. Without
 * [allowsStateReaders], a call of a function whose value depends on the whole shared state is reported.
 */
fun ExpEmbedding.checkReadOnlyVarReads(
    source: KtSourceElement,
    errors: ErrorCollectionContext,
    consumed: Set<SymbolicName> = emptySet(),
    allowsShared: Boolean = false,
    pictures: Pictures = Pictures.NONE,
    reached: PicturedObjects = PicturedObjects.NONE,
    bound: Set<SymbolicName> = emptySet(),
    allowsStateReaders: Boolean = allowsShared,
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
    fun ExpEmbedding.isShareable() = allowsShared && namesObjectWithout(bound)
    fun ExpEmbedding.isReadable() = reached.pathTo(this) != null || isShareable()
    fun checkElementRead(array: ExpEmbedding, receiverOwned: Boolean, elementType: TypeEmbedding = type) {
        val inColumn = !receiverOwned && elementType.isElementColumnType && array.isShareable()
        if (!inColumn || array.pathRoot()?.name in consumed)
            checkOwnedRead(array, receiverOwned || inColumn, ConversionOwnershipCondition.ReadKind.ARRAY_ELEMENT)
    }
    when {
        reached.holdsArrayOf(this) -> {}
        this is FieldAccess && sharedAccess == SharedAccess.COLUMN && receiver.isReadable() ->
            if (receiver.pathRoot()?.name in consumed)
                checkOwnedRead(receiver, receiverOwned = true, ConversionOwnershipCondition.ReadKind.VAR_PROPERTY, field.symbol)
        this is FieldAccess && field.accessPolicy == AccessPolicy.BY_RECEIVER_UNIQUENESS ->
            checkOwnedRead(receiver, receiverOwned, ConversionOwnershipCondition.ReadKind.VAR_PROPERTY, field.symbol)
        this is GenericArrayGet -> checkElementRead(array, receiverOwned)
        this is PrimitiveArrayGet -> checkElementRead(array, receiverOwned)
        this is ArrayIndexOf -> checkElementRead(array, receiverOwned, elementType)
        this is IntArrayContents -> checkOwnedRead(array, receiverOwned, ConversionOwnershipCondition.ReadKind.ARRAY_CONTENTS)
        this is OwnerMarkQuery -> if (!allowsShared) errors.reportUnsupportedFeature(
            nextSource, "`${kind.functionName}` in a `@Pure` function or a termination measure",
            UnsupportedReason.OWNER_MARK_QUERY,
        )
        this is StringBuilderRead -> checkOwnedRead(builder, receiverOwned, ConversionOwnershipCondition.ReadKind.STRING_BUILDER)
        this is FunctionCall -> checkArguments(nextSource, errors, consumed, pictures) { it.isReadable() }
    }
    if (!allowsStateReaders) checkStateReader(nextSource, errors, pictures)
    val childConsumed = if (this is Old) emptySet() else consumed
    children().forEach { it.checkReadOnlyVarReads(nextSource, errors, childConsumed, allowsShared, pictures, reached, bound + boundReferences(), allowsStateReaders) }
}

private fun ExpEmbedding.checkStateReader(source: KtSourceElement, errors: ErrorCollectionContext, pictures: Pictures) {
    val callee = (this as? FunctionCall)?.function ?: (this as? RepresentationObserverCall)?.observer ?: return
    if (callee.name in pictures.stateReaders) errors.reportUnsupportedFeature(
        source, "a call of the `@Pure` function '${callee.labelName}', which may read shared state, where a specification may not",
        UnsupportedReason.KOTLIN_CONSTRUCT,
    )
}

/** Reports the arguments that the called function reads and may not: the [consumed] ones, and shared ones that are not [readable]. */
private fun FunctionCall.checkArguments(
    source: KtSourceElement, errors: ErrorCollectionContext, consumed: Set<SymbolicName>, pictures: Pictures,
    readable: (ExpEmbedding) -> Boolean,
) {
    val reads = pictures.readsOf(function.name)
    args.forEachIndexed { index, arg ->
        val fields = reads[index]
        val condition = when {
            fields == null && !function.formalArgs[index].isUnique -> return@forEachIndexed
            arg.pathRoot()?.name in consumed ->
                ConversionOwnershipCondition.ConsumedArgument(checkNotNull(arg.conversionOwnershipPath()), function.symbol)
            fields == null || ownedArguments[index] == true || readable(arg) -> return@forEachIndexed
            else -> ConversionOwnershipCondition.PicturedArgument(
                arg.conversionOwnershipPath(), function.callee, fields.mapNotNull { it.symbol },
            )
        }
        errors.reportUnsupportedOwnership((arg as? WithPosition)?.source ?: source, condition)
    }
}

/** The variable that [this] binds if it is a quantifier over references. */
private fun ExpEmbedding.boundReferences(): Set<SymbolicName> {
    val variable = (this as? ForAllEmbedding)?.variable ?: (this as? ExistsEmbedding)?.variable
    return setOfNotNull(variable?.takeIf { it.type.injectionOrNull == null }?.name)
}

private fun ExpEmbedding.namesObjectWithout(bound: Set<SymbolicName>) =
    namesObject() && subtree().none { it is VariableEmbedding && it.name in bound }

/** Whether [this] receiver is a variable, the value of a property, an array element or `null`, rather than a choice between objects or a call. */
private fun ExpEmbedding.namesObject(): Boolean = when (val exp = ignoringCastsAndMetaNodes()) {
    is VariableEmbedding, is FieldAccess, is PrimitiveFieldAccess, is UniqueValAccess, is GenericArrayGet, NullLit -> true
    is FunctionCall -> exp.function.callee is FirPropertySymbol
    else -> false
}

/**
 * Applies [checkReadOnlyVarReads] to the loop invariants and verification probe conditions of [this] impure body.
 */
fun ExpEmbedding.checkSpecificationVarReads(source: KtSourceElement, errors: ErrorCollectionContext, pictures: Pictures) {
    fun ExpEmbedding.check(at: KtSourceElement, allowsShared: Boolean) =
        checkReadOnlyVarReads(at, errors, allowsShared = allowsShared, pictures = pictures)
    preorder(source).forEach { (embedding, embeddingSource) ->
        val specSource = embeddingSource ?: source
        when (embedding) {
            is While -> {
                embedding.invariants.forEach { it.check(specSource, allowsShared = true) }
                embedding.variant?.measures?.forEach { it.check(specSource, allowsShared = false) }
            }
            is Assert -> embedding.exp.check(specSource, allowsShared = true)
            is Refute -> embedding.exp.check(specSource, allowsShared = true)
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
