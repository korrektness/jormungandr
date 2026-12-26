package org.jetbrains.kotlin.formver.core.linearization

import org.jetbrains.kotlin.formver.core.conversion.ElementColumn
import org.jetbrains.kotlin.formver.core.asPosition
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.GenericArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.contentsField
import org.jetbrains.kotlin.formver.core.embeddings.types.injection
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Field
import org.jetbrains.kotlin.formver.viper.ast.Position
import org.jetbrains.kotlin.formver.viper.ast.eq
import org.jetbrains.kotlin.formver.viper.ast.Stmt
import org.jetbrains.kotlin.formver.viper.ast.Type

/** The element storage of an array class that a vararg parameter passes, for [VarargArray]. */
internal class VarargArrayModel(
    val predicate: (Exp) -> Exp.PredicateAccess,
    val contents: Field,
    val size: (Exp) -> Exp,
    val elementType: Type,
    val elementOf: (Exp, Position) -> Exp,
) {
    /** Gives the fresh [array] its unique predicate and the elements [elements]. */
    fun allocate(ctx: LinearizationContext, array: Exp, elements: Exp) {
        val pos = ctx.source.asPosition
        ctx.addStatement { Stmt.Inhale(predicate(array), pos) }
        ctx.addStatement { Stmt.Inhale(Exp.Unfolding(predicate(array), array.fieldAccess(contents, pos) eq elements, pos), pos) }
    }

    /**
     * Copies the array [value] that [source] evaluated to into a fresh array, and returns the copy's elements. The
     * copy has the size of [value], and its elements equal those of [value] when [sourceOwned] makes them readable. They
     * are unknown when one of [evaluatedSince], evaluated between [value] and the copy, may have moved or replaced an owned array.
     */
    fun copy(
        ctx: LinearizationContext, source: ExpEmbedding, value: Exp, sourceOwned: Boolean, evaluatedSince: List<ExpEmbedding>,
    ): Exp {
        val pos = ctx.source.asPosition
        val copy = ctx.freshAnonVar(source.type).toLocalVarUse(pos)
        ctx.addStatement { Stmt.New(copy, emptyList(), pos) }
        ctx.addStatement { Stmt.Inhale(predicate(copy), pos) }
        ctx.addStatement { Stmt.Inhale(size(copy) eq size(value), pos) }
        val state = ctx.foldState
        val path = ctx.ownedReceiverPath(source, sourceOwned)
            ?.takeIf { evaluatedSince.isEmpty() || state?.holds(it) == true && !mayReassign(it, evaluatedSince) }
        if (state != null && path != null) {
            state.openOwn(ctx, path)
            ctx.addStatement {
                Stmt.Inhale(Exp.Unfolding(predicate(copy), copy.fieldAccess(contents, pos) eq value.fieldAccess(contents, pos), pos), pos)
            }
        } else if (!sourceOwned && ctx.typeResolver.sharedColumns.tracksElements(ElementColumn(PrimitiveArrayEmbedding.of(source.type.pretype)))) {
            val elements = ctx.unownedContents(source, false, value, size(value), ElementColumn(PrimitiveArrayEmbedding.of(source.type.pretype)))
            ctx.addStatement {
                Stmt.Inhale(Exp.Unfolding(predicate(copy), copy.fieldAccess(contents, pos) eq elements, pos), pos)
            }
        }
        return Exp.Unfolding(predicate(copy), copy.fieldAccess(contents, pos), pos)
    }

    companion object {
        fun of(type: TypeEmbedding): VarargArrayModel? {
            PrimitiveArrayEmbedding.of(type.pretype)?.let { kind ->
                return VarargArrayModel(
                    { kind.uniquePredicateAccess(it) }, contentsField, { PrimitiveArrayEmbedding.arraySize(it) }, Type.Int,
                ) { ref, pos -> kind.element.type.injection.fromRef(ref, pos = pos) }
            }
            if (type.pretype != GenericArrayEmbedding.classType) return null
            return VarargArrayModel(
                { GenericArrayEmbedding.uniquePredicateAccess(it) }, GenericArrayEmbedding.contentsField,
                { GenericArrayEmbedding.arraySize(it) }, Type.Ref,
            ) { ref, _ -> ref }
        }
    }
}
