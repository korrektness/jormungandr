/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.linearization

import org.jetbrains.kotlin.formver.core.asPosition
import org.jetbrains.kotlin.formver.core.conversion.ElementRead
import org.jetbrains.kotlin.formver.core.conversion.PropertyRead
import org.jetbrains.kotlin.formver.core.conversion.picturedRead
import org.jetbrains.kotlin.formver.core.domains.PictureDomain
import org.jetbrains.kotlin.formver.core.domains.PictureTreeDomain
import org.jetbrains.kotlin.formver.core.domains.domainVar
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Type

private fun LinearizationContext.variablePicture(exp: ExpEmbedding, type: Type): Exp? =
    (exp.ignoringCastsAndMetaNodes() as? VariableEmbedding)?.let { pictures[it.name] }?.takeIf { it.type == type }

/** The picture, other than a tree, that the linearized `@Pure` function has of the object [exp]. */
internal fun LinearizationContext.pictureOf(exp: ExpEmbedding): Exp? = variablePicture(exp, PictureDomain.pictureType)
    ?: treeOf(exp)?.let { typeResolver.pictures.pictureOfRoot(it, source.asPosition) }

/** The tree that the linearized `@Pure` function has of [exp], an object that it reaches from a parameter with a tree. */
internal fun LinearizationContext.treeOf(exp: ExpEmbedding): Exp? {
    if (pictures.isEmpty()) return null
    variablePicture(exp, PictureTreeDomain.treeType)?.let { return it }
    val read = exp.picturedRead() ?: return null
    val parent = treeOf(read.parent) ?: return null
    val pos = source.asPosition
    return when (read) {
        is PropertyRead -> PictureTreeDomain.child(parent, read.property.name, read.type.runtimeType, pos)
        is ElementRead -> PictureTreeDomain.elementChild(
            parent, read.array.property.name, read.index.toLinearizable(source).toViperBuiltinType(this), read.type.runtimeType, pos,
        )
    }
}

/** What the property with [column] holds on [receiver], if the linearized `@Pure` function has a picture of [receiver]. */
internal fun LinearizationContext.picturedValue(receiver: ExpEmbedding, column: SymbolicName): Exp? {
    val pos = source.asPosition
    return variablePicture(receiver, PictureDomain.pictureType)?.let { PictureDomain.valueIn(it, column, pos) }
        ?: treeOf(receiver)?.let { PictureTreeDomain.valueIn(it, column, pos) }
}

/** Element [index] that [read] takes from the held array [array], if the linearized `@Pure` function has a tree of the object that holds it. */
internal fun LinearizationContext.picturedElement(read: ExpEmbedding, array: Exp, index: Exp): Exp? {
    val element = read.picturedRead() as? ElementRead ?: return null
    val tree = treeOf(element.parent) ?: return null
    val pos = source.asPosition
    val elements = afterEvaluating(array, PictureTreeDomain.elementsIn(tree, element.array.property.name, pos))
    return typeResolver.sharedColumns.typedElement(Exp.SeqIndex(elements, index, pos), element.type, pos)
}

/** [value], which does not mention [operand], where evaluating [operand] may have obligations of its own. */
internal fun LinearizationContext.afterEvaluating(operand: Exp, value: Exp): Exp {
    if (!operand.isPartial()) return value
    val names = generateSequence(0) { it + 1 }.map { domainVar(if (it == 0) "receiver" else "receiver$it", Type.Ref) }
    return Exp.LetBinding(names.first { !value.binds(it.name) }.decl(), operand, value, source.asPosition)
}

private fun Exp.isPartial(): Boolean = when (this) {
    is Exp.FuncApp, is Exp.SeqIndex, is Exp.Div, is Exp.Mod, is Exp.FieldAccess, is Exp.Unfolding -> true
    else -> subExps().any { it.isPartial() }
}

private fun Exp.binds(name: SymbolicName): Boolean = this is Exp.LetBinding && variable.name == name || subExps().any { it.binds(name) }
