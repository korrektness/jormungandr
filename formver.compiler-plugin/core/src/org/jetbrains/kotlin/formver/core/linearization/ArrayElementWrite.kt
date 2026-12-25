package org.jetbrains.kotlin.formver.core.linearization

import org.jetbrains.kotlin.formver.core.asPosition
import org.jetbrains.kotlin.formver.core.conversion.ElementColumn
import org.jetbrains.kotlin.formver.core.embeddings.types.GenericArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.injection
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Exp.Companion.toConjunction
import org.jetbrains.kotlin.formver.viper.ast.Position
import org.jetbrains.kotlin.formver.viper.ast.Stmt
import org.jetbrains.kotlin.formver.viper.ast.Type

/**
 * Stores [value] at [index] of the sequence field [contents]. Without [pointwise] the field becomes the update
 * `contents[index := value]`. With [pointwise] it becomes a fresh sequence whose length, element [index] and every other
 * element are equated with those of the update, so no update term reaches the verifier.
 */
fun LinearizationContext.writeElement(contents: Exp.FieldAccess, index: Exp, value: Exp, pointwise: Boolean) {
    val pos = source.asPosition
    if (!pointwise) {
        addStatement { Stmt.FieldAssign(contents, Exp.SeqUpdate(contents, index, value, pos), pos) }
        return
    }
    val type = contents.field.type as Type.Seq
    val before = freshViperVar(type)
    val after = freshViperVar(type)
    addDeclaration(before.decl())
    addDeclaration(after.decl())
    addStatement { Stmt.LocalVarAssign(before.use(), contents, pos) }
    addStatement { Stmt.FieldAssign(contents, after.use(), pos) }
    val k = freshViperVar(Type.Int)
    val frame = Exp.forall(k) { k ->
        simpleTrigger { Exp.SeqIndex(contents, k) }
        simpleTrigger { Exp.SeqIndex(before.use(), k) }
        assumption { Exp.LeCmp(Exp.IntLit(0), k) }
        assumption { Exp.LtCmp(k, Exp.SeqLength(before.use())) }
        assumption { Exp.NeCmp(k, index) }
        Exp.EqCmp(Exp.SeqIndex(contents, k), Exp.SeqIndex(before.use(), k))
    }
    val facts = listOf(
        Exp.EqCmp(Exp.SeqLength(contents), Exp.SeqLength(before.use())),
        Exp.EqCmp(Exp.SeqIndex(contents, index), value),
        frame,
    )
    addStatement { Stmt.Inhale(facts.toConjunction(), pos) }
}

/** The elements of the shared [array] in [column], as a fresh sequence in the form that an owned array stores. */
internal fun LinearizationContext.sharedContents(array: Exp, column: ElementColumn): Exp {
    val pos = source.asPosition
    val columns = typeResolver.sharedColumns
    val elements = columns.elementsOf(array, column, pos)
    val primitive = column.arrayClass
    if (primitive != null) {
        val type = primitive.element.type
        return converted(elements, Type.Int) { type.injection.fromRef(columns.typedElement(it, type, pos), pos = pos) }
    }
    val saved = freshViperVar(Type.Seq(Type.Ref))
    addDeclaration(saved.decl())
    addStatement { Stmt.LocalVarAssign(saved.use(), elements, pos) }
    return saved.use()
}

/** [contents] of an owned array of class [primitive] or `Array<T>` in the form that a column stores. */
internal fun LinearizationContext.boxedContents(contents: Exp, primitive: PrimitiveArrayEmbedding?): Exp {
    if (primitive == null) return contents
    return converted(contents, Type.Ref) { primitive.element.type.injection.toRef(it, pos = source.asPosition) }
}

/** A fresh sequence that holds [convert] of each element of [from]. */
private fun LinearizationContext.converted(from: Exp, elementType: Type, convert: (Exp) -> Exp): Exp {
    val pos = source.asPosition
    val result = freshViperVar(Type.Seq(elementType))
    addDeclaration(result.decl())
    val elements = Exp.forall(freshViperVar(Type.Int)) { k ->
        simpleTrigger { Exp.SeqIndex(result.use(), k) }
        simpleTrigger { Exp.SeqIndex(from, k) }
        assumption { Exp.LeCmp(Exp.IntLit(0), k) }
        assumption { Exp.LtCmp(k, Exp.SeqLength(from)) }
        Exp.EqCmp(Exp.SeqIndex(result.use(), k), convert(Exp.SeqIndex(from, k)))
    }
    addStatement { Stmt.Inhale(listOf(Exp.EqCmp(Exp.SeqLength(result.use()), Exp.SeqLength(from)), elements).toConjunction(), pos) }
    return result.use()
}

/** Sets the elements of the shared [array] in [column] to [contents], given in the form that an owned array stores. */
internal fun LinearizationContext.writeSharedContents(array: Exp, contents: Exp, column: ElementColumn) {
    val stored = boxedContents(contents, column.arrayClass)
    addStatement { typeResolver.sharedColumns.writeElements(array, column, stored, source.asPosition) }
}

/** Makes the elements of the shared [array] in [column] unknown. */
internal fun LinearizationContext.forgetSharedElements(array: Exp, column: ElementColumn) {
    val pos = source.asPosition
    val size = if (column.arrayClass == null) GenericArrayEmbedding.arraySize(array, pos) else PrimitiveArrayEmbedding.arraySize(array, pos)
    writeSharedContents(array, unknownArrayContents(size, column.arrayClass), column)
}

/** Stores the reference [value] at [index] of the shared [array] in [column], when the program has that column. */
internal fun LinearizationContext.writeSharedElement(array: Exp, column: ElementColumn, index: Exp, value: Exp) {
    val columns = typeResolver.sharedColumns
    checkChange(columns.changedBy(array, column))
    if (!columns.tracksElements(column)) return forgetSharedVersion()
    val pos = source.asPosition
    addStatement { columns.writeElements(array, column, Exp.SeqUpdate(columns.elementsOf(array, column, pos), index, value, pos), pos) }
    recordSharedWrite(column)
}

/** Replaces the [count] elements of the shared [array] in [column] from [offset] on by the references [stored]. */
internal fun LinearizationContext.writeSharedSlice(array: Exp, column: ElementColumn, offset: Exp, count: Exp, stored: Exp) {
    val pos = source.asPosition
    val elements = typeResolver.sharedColumns.elementsOf(array, column, pos)
    addStatement { typeResolver.sharedColumns.writeElements(array, column, elements.withSlice(offset, count, stored, pos), pos) }
}

/** This sequence with the [count] elements from [offset] on replaced by [replacement]. */
internal fun Exp.withSlice(offset: Exp, count: Exp, replacement: Exp, pos: Position): Exp =
    Exp.SeqAppend(Exp.SeqAppend(Exp.SeqTake(this, offset, pos), replacement, pos), Exp.SeqDrop(this, Exp.Add(offset, count, pos), pos), pos)
