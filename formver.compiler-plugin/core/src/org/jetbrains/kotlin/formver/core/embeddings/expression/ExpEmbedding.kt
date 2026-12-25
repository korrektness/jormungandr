/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.expression

import org.jetbrains.kotlin.formver.core.conversion.AccessPolicy
import org.jetbrains.kotlin.formver.core.conversion.SharedAccess
import org.jetbrains.kotlin.formver.core.embeddings.ExpVisitor
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.expression.debug.*
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.UniqueValStep
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.purity.PurityContext
import org.jetbrains.kotlin.formver.core.names.SimpleNameResolver
import org.jetbrains.kotlin.formver.viper.NameResolver
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.PermExp

/**
 * A node of SnaKt's own expression tree. Every concrete node is a [CallNode], a [WriteNode], a [ForgetNode] or a [PlainNode].
 *
 * A query over the tree whose default would mean "no effect" matches these kinds in a `when` without `else` and names each
 * [CallNode], so that it does not compile until it has an answer for a new call.
 */
sealed interface ExpEmbedding : DebugPrintable {
    val type: TypeEmbedding

    /**
     * The original Kotlin source's role for the generated expression embedding.
     */
    val sourceRole: SourceRole?
        get() = null

    fun ignoringCasts(): ExpEmbedding = this

    /**
     * Meta nodes are nodes like `WithPosition`.
     */
    fun ignoringMetaNodes(): ExpEmbedding = this

    fun ignoringCastsAndMetaNodes(): ExpEmbedding = this

    fun children(): Sequence<ExpEmbedding> = emptySequence()
    fun <R> accept(v: ExpVisitor<R>): R
    fun isValid(ctx: PurityContext): Boolean = true

    context(nameResolver: NameResolver)
    override val debugTreeView: TreeView
        get() = accept(DebugTreeViewVisitor(nameResolver))
}

sealed class ToViperBuiltinMisuseError(msg: String) : RuntimeException(msg)

class ToViperBuiltinOnlyError(exp: ExpEmbedding, nameResolver: NameResolver = SimpleNameResolver()) :
    ToViperBuiltinMisuseError(with(nameResolver) { "${exp.debugTreeView.print()} can only be translated to Viper built-in type" })

data class PrimitiveFieldAccess(val inner: ExpEmbedding, val field: FieldEmbedding) :
    PlainNode {
    override val type: TypeEmbedding
        get() = this.field.type

    override fun <R> accept(v: ExpVisitor<R>): R = v.visitPrimitiveFieldAccess(this)
    override fun children(): Sequence<ExpEmbedding> = sequenceOf(inner)
}

/**
 * [receiverOwned] says whether the uniqueness checker finds the receiver `Unique` before the read. [sharedAccess] is how
 * the read relates to the shared state, and `null` when it does not.
 */
data class FieldAccess(
    val receiver: ExpEmbedding,
    val field: FieldEmbedding,
    val receiverOwned: Boolean = false,
    val sharedAccess: SharedAccess? = null,
) : PlainNode {
    override val type: TypeEmbedding = field.type

    override fun <R> accept(v: ExpVisitor<R>): R = v.visitFieldAccess(this)
    override fun children(): Sequence<ExpEmbedding> = sequenceOf(receiver)
}

/**
 * A read of the `@Unique` `val` [step] on [receiver]. The value needs no permission; when [receiverOwned], it is the
 * owned path through [step], whose predicate is nested in the receiver's.
 *
 * [receiverOwned] says whether the uniqueness checker finds the receiver `Unique` before the read.
 */
data class UniqueValAccess(
    val receiver: ExpEmbedding,
    val step: UniqueValStep,
    val receiverOwned: Boolean = false,
) : PlainNode {
    override val type: TypeEmbedding = step.type

    override fun <R> accept(v: ExpVisitor<R>): R = v.visitUniqueValAccess(this)
    override fun children(): Sequence<ExpEmbedding> = sequenceOf(receiver)
}

/**
 * Represents a combination of `Assign` + `FieldAccess`.
 *
 * [receiverOwned] says whether the uniqueness checker finds the receiver `Unique` before the write, and [sharedAccess]
 * how the write relates to the shared state, or `null` when it does not.
 */
data class FieldModification(
    val receiver: ExpEmbedding,
    val field: FieldEmbedding,
    val newValue: ExpEmbedding,
    val receiverOwned: Boolean = false,
    val constructionWrite: Boolean = false,
    val sharedAccess: SharedAccess? = null,
) : WriteNode {
    override val type: TypeEmbedding = buildType { unit() }

    override fun children(): Sequence<ExpEmbedding> = sequenceOf(receiver, newValue)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitFieldModification(this)

    /**
     * Whether the write leaves the field itself as it is: the field's access follows receiver uniqueness and [receiver] is not owned. This
     * holds on `@Manual` classes too, since the checker decides ownership there as well. Reads through such a receiver
     * keep direct field access on `@Manual` classes, so they still need the predicate the user unfolded.
     */
    val dropsWrite: Boolean
        get() = this.field.accessPolicy == AccessPolicy.BY_RECEIVER_UNIQUENESS && !receiverOwned && !constructionWrite
}

data class FieldAccessPermissions(val inner: ExpEmbedding, val field: FieldEmbedding, val perm: PermExp) :
    PlainNode {
    override val type: TypeEmbedding = buildType { boolean() }

    override fun <R> accept(v: ExpVisitor<R>): R = v.visitFieldAccessPermissions(this)
    override fun children(): Sequence<ExpEmbedding> = sequenceOf(inner)
}

// Ideally we would use the predicate, but due to the possibility of recursion this is inconvenient at present.
data class PredicateAccessPermissions(
    val predicateName: SymbolicName,
    val args: List<ExpEmbedding>,
    val perm: PermExp,
    override val sourceRole: SourceRole? = null,
) :
    PlainNode {
    override val type: TypeEmbedding = buildType { boolean() }

    override fun <R> accept(v: ExpVisitor<R>): R = v.visitPredicateAccessPermissions(this)
    override fun children(): Sequence<ExpEmbedding> = args.asSequence()
}

/**
 * [targetOwned] is set for an assignment in the source: whether the uniqueness checker finds [lhs] `Unique` after it.
 */
data class Assign(val lhs: VariableEmbedding, val rhs: ExpEmbedding, val targetOwned: Boolean? = null) : WriteNode {
    override val type: TypeEmbedding = lhs.type

    override fun children(): Sequence<ExpEmbedding> = sequenceOf(lhs, rhs)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitAssign(this)
}

/**
 * [targetOwned] is set for a declaration in the source: whether the uniqueness checker finds [variable] `Unique`
 * after it.
 */
data class Declare(
    val variable: VariableEmbedding,
    val initializer: ExpEmbedding?,
    val targetOwned: Boolean? = null,
) : PlainNode {
    override val type: TypeEmbedding = buildType { unit() }

    override fun children(): Sequence<ExpEmbedding> = listOfNotNull(variable, initializer).asSequence()
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitDeclare(this)
}
