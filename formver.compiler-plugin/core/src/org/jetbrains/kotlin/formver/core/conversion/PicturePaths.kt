/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.types.ConeClassLikeType
import org.jetbrains.kotlin.fir.types.type
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.unwrapUseSiteSubstitutionOverrides
import org.jetbrains.kotlin.formver.core.domains.PictureTreeDomain
import org.jetbrains.kotlin.formver.core.embeddings.expression.Declare
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.FieldAccess
import org.jetbrains.kotlin.formver.core.embeddings.expression.FunctionCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.GenericArrayGet
import org.jetbrains.kotlin.formver.core.embeddings.expression.PrimitiveArrayGet
import org.jetbrains.kotlin.formver.core.embeddings.expression.UniqueValAccess
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.assignedVariable
import org.jetbrains.kotlin.formver.core.embeddings.expression.subtree
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.Exp

/** A read of a stored value of the shared object [parent]. */
sealed interface PicturedRead {
    val parent: ExpEmbedding
}

/** A read of the stored [property], which objects of the runtime type [owner] have, as a value of [type]. [field] is its backing field if it is a `var`. */
data class PropertyRead(
    override val parent: ExpEmbedding, val property: PictureTreeDomain.Property, val owner: Exp, val type: TypeEmbedding, val field: FieldEmbedding?,
    private val symbol: FirPropertySymbol?,
) : PicturedRead {
    /** Whether the declaration of the property gives the class of the elements of its array, rather than a type parameter. */
    val declaresElementClass: Boolean
        get() = symbol?.unwrapUseSiteSubstitutionOverrides()?.unwrapFakeOverrides()?.resolvedReturnType?.typeArguments?.singleOrNull()?.type is ConeClassLikeType
}

/** A read of element [index] as a value of [type] from the array that [array] reads, whose elements are in [column]. */
data class ElementRead(val array: PropertyRead, val index: ExpEmbedding, val type: TypeEmbedding, val column: ElementColumn) : PicturedRead {
    override val parent: ExpEmbedding get() = array.parent
}

/** The read of a stored property or of an element of a held array that [this] is, if it reads a shared object. */
internal fun ExpEmbedding.picturedRead(): PicturedRead? = when (val exp = ignoringCastsAndMetaNodes()) {
    is GenericArrayGet -> if (exp.held && !exp.receiverOwned) exp.array.propertyRead()?.let { ElementRead(it, exp.index, exp.type, ElementColumn(null, held = true)) } else null
    is PrimitiveArrayGet -> if (exp.held && !exp.receiverOwned) exp.array.propertyRead()?.let { ElementRead(it, exp.index, exp.type, ElementColumn(exp.kind, held = true)) } else null
    else -> exp.propertyRead()
}

private fun ExpEmbedding.propertyRead(): PropertyRead? = when (val exp = ignoringCastsAndMetaNodes()) {
    is FieldAccess -> if (exp.sharedAccess != SharedAccess.COLUMN) null
        else PropertyRead(exp.receiver, PictureTreeDomain.Property(exp.field.columnName, isVar = true), exp.field.containingClass!!.runtimeType, exp.type, exp.field, exp.field.symbol)
    is UniqueValAccess -> if (exp.receiverOwned) null
        else PropertyRead(exp.receiver, PictureTreeDomain.Property(exp.step.name, isVar = false), exp.step.containingClass.runtimeType, exp.type, field = null, exp.step.symbol)
    is FunctionCall -> if (!exp.readsStoredVal() || exp.ownedArguments[0] == true) null
        else PropertyRead(exp.args.single(), PictureTreeDomain.Property(exp.function.name, isVar = false), exp.function.formalArgs.single().type.runtimeType, exp.type, field = null, exp.function.callee as? FirPropertySymbol)
    else -> null
}

/** Whether [this] calls the getter of a member `val` whose value never changes. A getter with a body of its own has a symbol. */
private fun FunctionCall.readsStoredVal(): Boolean =
    function.symbol == null && function.callee != null && function.formalArgs.size == 1 && function.dispatchReceiver != null

/**
 * The objects that a `@Pure` function reaches from its shared parameters [roots], through the reads of stored properties
 * and of elements of held arrays. In [body] a local that is never assigned after its declaration stands for its initializer.
 */
class PicturedObjects(private val roots: Set<SymbolicName>, body: ExpEmbedding?) {
    private val locals: Map<SymbolicName, ExpEmbedding> = body?.fixedLocals().orEmpty()

    /** The way to an object: the parameter it starts from, and the reads that follow, in order. */
    data class Path(val root: SymbolicName, val reads: List<PicturedRead>)

    /** The way to the object that [exp] denotes, or `null` if [exp] is not known to denote one that the function reaches. */
    fun pathTo(exp: ExpEmbedding): Path? {
        val inner = exp.ignoringCastsAndMetaNodes()
        if (inner is VariableEmbedding) return if (inner.name in roots) Path(inner.name, emptyList()) else locals[inner.name]?.let(::pathTo)
        val read = inner.picturedRead() ?: return null
        return pathTo(read.parent)?.let { Path(it.root, it.reads + read) }
    }

    /** Whether [exp] reads an element of an array that one of these objects holds. */
    fun holdsArrayOf(exp: ExpEmbedding): Boolean = (exp.picturedRead() as? ElementRead)?.let { pathTo(it.parent) } != null

    companion object {
        val NONE = PicturedObjects(emptySet(), body = null)
    }
}

/** The initializers of the locals that [this] body declares and never assigns, by name. */
internal fun ExpEmbedding.fixedLocals(): Map<SymbolicName, ExpEmbedding> {
    val nodes = subtree().toList()
    val assigned = nodes.mapNotNull { it.assignedVariable()?.name }.toSet()
    return nodes.filterIsInstance<Declare>().filter { it.variable.name !in assigned }
        .mapNotNull { declaration -> declaration.initializer?.let { declaration.variable.name to it } }.toMap()
}
