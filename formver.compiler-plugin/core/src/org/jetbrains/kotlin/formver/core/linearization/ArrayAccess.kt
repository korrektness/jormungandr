package org.jetbrains.kotlin.formver.core.linearization

import org.jetbrains.kotlin.formver.core.conversion.ElementColumn
import org.jetbrains.kotlin.formver.core.conversion.isElementColumnType
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.formver.core.asPosition
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain.Companion.isOf
import org.jetbrains.kotlin.formver.core.embeddings.*
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.asInfo
import org.jetbrains.kotlin.formver.core.embeddings.callables.toFuncApp
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.GenericArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.contentsField
import org.jetbrains.kotlin.formver.core.embeddings.types.injectionOrNull
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Position
import org.jetbrains.kotlin.formver.viper.ast.eq
import org.jetbrains.kotlin.formver.viper.ast.Stmt
import org.jetbrains.kotlin.formver.viper.ast.Type

/** That the contents of the array [root], held folded, are those it held at [entry]. */
internal fun unchangedContents(root: VariableEmbedding, entry: SymbolicName): Exp {
    val array = root.toLocalVarUse()
    val contents = PrimitiveArrayEmbedding.of(root.type.pretype)?.let {
        Exp.Unfolding(it.uniquePredicateAccess(array), array.fieldAccess(contentsField))
    } ?: Exp.Unfolding(GenericArrayEmbedding.uniquePredicateAccess(array), array.fieldAccess(GenericArrayEmbedding.contentsField))
    return Exp.WithInfo(contents eq Exp.LabelledOld(contents, entry), SourceRole.Proof(KotlinCondition.ProofClause.LOOP_INVARIANT).asInfo)
}

internal fun arraySizeOf(array: Exp, primitive: PrimitiveArrayEmbedding?, pos: Position): Exp =
    if (primitive == null) GenericArrayEmbedding.arraySize(array, pos) else PrimitiveArrayEmbedding.arraySize(array, pos)

internal fun contentsOf(array: Exp, primitive: PrimitiveArrayEmbedding?, pos: Position): Exp.FieldAccess =
    array.fieldAccess(if (primitive == null) GenericArrayEmbedding.contentsField else contentsField, pos)

internal fun LinearizationContext.assertArrayBounds(vararg conditions: Exp) = conditions.forEach { condition ->
    addStatement { Stmt.Assert(condition, source.asPosition, SourceRole.Proof(KotlinCondition.ProofClause.ASSERTION).asInfo) }
}

/** Assert that [index] is a valid index into [array], reporting a failure as an array bounds error. */
internal fun LinearizationContext.assertInBounds(array: Exp, index: Exp, arraySymbol: FirBasedSymbol<*>?, generic: Boolean = false) {
    val pos = source.asPosition
    fun role(bound: SourceRole.ArrayElementAccessCheck.Bound) = SourceRole.ArrayElementAccessCheck(bound, arraySymbol).asInfo
    addStatement { Stmt.Assert(Exp.GeCmp(index, Exp.IntLit(0), pos, role(SourceRole.ArrayElementAccessCheck.Bound.NEGATIVE)), pos) }
    addStatement {
        Stmt.Assert(Exp.LtCmp(index, if (generic) GenericArrayEmbedding.arraySize(array, pos) else PrimitiveArrayEmbedding.arraySize(array, pos), pos, role(SourceRole.ArrayElementAccessCheck.Bound.NOT_BELOW_SIZE)), pos)
    }
}

internal fun LinearizationVisitor.arrayElementRead(
    read: ExpEmbedding,
    receiver: ExpEmbedding,
    indexExpression: ExpEmbedding,
    receiverOwned: Boolean,
    arraySymbol: FirBasedSymbol<*>?,
    column: ElementColumn,
): Linearizable = object : DirectResultLinearizable(read, this) {
    override fun toViperUnusedResult(ctx: LinearizationContext) {
        val value = toViper(ctx)
        if (ctx is PureExpLinearizer) ctx.evaluateUnused(value)
    }

    override fun toViper(ctx: LinearizationContext): Exp {
        val array = snapshotBefore(receiver.accept(this@arrayElementRead).toViper(ctx), listOf(indexExpression), ctx)
        val index = indexExpression.accept(this@arrayElementRead).toViperBuiltinType(ctx)
        if (column.held) {
            val heldRead = ctx.addSharedLawElementRead(array, column, index, read.type) ?: ctx.picturedElement(read, array, index)
            if (heldRead != null) return heldRead
        }
        val path = ctx.ownedReceiverPath(receiver, receiverOwned)
        val primitive = column.arrayClass
        if (ctx.logicOperatorPolicy == LogicOperatorPolicy.CONVERT_TO_IF)
            ctx.assertInBounds(array, index, arraySymbol, generic = primitive == null)
        if (!receiverOwned) {
            val sharedRead = ctx.readSharedElement(receiver, array, column, index, read.type, listOf(receiver, indexExpression))
            if (sharedRead != null) return sharedRead
        }
        val pos = ctx.source.asPosition
        return if (primitive == null) {
            ctx.addOwnedRead(
                GenericArrayEmbedding.uniquePredicateAccess(array, pos),
                GenericArrayEmbedding.element(array, index, pos), read.type, path, valueIsReference = true,
            )
        } else {
            ctx.addOwnedRead(
                primitive.uniquePredicateAccess(array, pos),
                PrimitiveArrayEmbedding.element(array, index, pos), read.type, path, valueIsReference = false,
            )
        }
    }
}

/**
 * The contents of the array [value] that [source] evaluated to and no held path names, in the form of an owned array:
 * the shared elements when these have a column and the array is not [owned], and otherwise unknown.
 */
internal fun LinearizationContext.unownedContents(
    source: ExpEmbedding, owned: Boolean, value: Exp, size: Exp, column: ElementColumn,
    operands: List<ExpEmbedding> = listOf(source),
): Exp {
    if (owned || !typeResolver.sharedColumns.tracksElements(column)) return unknownArrayContents(size, column.arrayClass)
    forgetYieldedOwned(listOf(source), operands)
    return sharedContents(value, column)
}

/** The contents of an array of class [primitive] or `Array<T>` whose [count] elements are all the reference [element]. */
internal fun repeated(element: Exp, count: Exp, primitive: PrimitiveArrayEmbedding?, pos: Position): Exp =
    if (primitive == null) GenericArrayEmbedding.repeatFunction.toFuncApp(listOf(element, count), pos)
    else PrimitiveArrayEmbedding.repeatFunction.toFuncApp(
        listOf(primitive.element.type.injectionOrNull!!.fromRef(element, pos = pos), count), pos,
    )

/** Element [index] of the shared [array] in [column] that [source] evaluated to, or `null` where no column holds it. */
internal fun LinearizationContext.readSharedElement(
    source: ExpEmbedding, array: Exp, column: ElementColumn, index: Exp, type: TypeEmbedding,
    operands: List<ExpEmbedding>,
): Exp? {
    if (typeResolver.sharedColumns.tracksElements(column)) forgetYieldedOwned(listOf(source), operands)
    return addSharedElementRead(array, column, index, type)
}

internal fun ExpEmbedding.isUnownedElementRead(): Boolean =
    (ignoringMetaNodes() as? GenericArrayGet)?.let { !it.receiverOwned && it.type.isElementColumnType } == true

/**
 * A fresh sequence of [size] elements, for what an array that is not owned holds when it is read. The elements of a
 * [primitive] array lie in its element type's range.
 */
internal fun LinearizationContext.unknownArrayContents(size: Exp, primitive: PrimitiveArrayEmbedding?): Exp {
    val pos = source.asPosition
    val contents = freshViperVar(Type.Seq(if (primitive == null) Type.Ref else Type.Int))
    addDeclaration(contents.decl())
    addStatement { Stmt.Inhale(Exp.SeqLength(contents.use(), pos) eq size, pos) }
    if (primitive != null) {
        addStatement {
            Stmt.Inhale(Exp.forall(freshViperVar(Type.Int)) { i ->
                assumption { Exp.LeCmp(Exp.IntLit(0), i) }
                assumption { Exp.LtCmp(i, size) }
                primitive.element.range(simpleTrigger { Exp.SeqIndex(contents.use(), i) })
            }, pos)
        }
    }
    return contents.use()
}

/** Assumes, as a read would, that each element of [contents] below all of [bounds] has the static type [type]. */
internal fun LinearizationContext.assumeElementTypes(contents: Exp, bounds: List<Exp>, type: TypeEmbedding) = addStatement {
    Stmt.Inhale(Exp.forall(freshViperVar(Type.Int)) { i ->
        assumption { Exp.LeCmp(Exp.IntLit(0), i) }
        bounds.forEach { assumption { Exp.LtCmp(i, it) } }
        simpleTrigger { Exp.SeqIndex(contents, i) } isOf type.runtimeType
    }, source.asPosition)
}

internal fun LinearizationContext.copyArraySlice(
    result: VariableEmbedding,
    primitive: PrimitiveArrayEmbedding?,
    contents: Exp,
    from: Exp,
    count: Exp,
    newSize: Exp?,
): Exp {
    val pos = source.asPosition
    val elements = if (newSize == null) Exp.SeqTake(Exp.SeqDrop(contents, from, pos), count, pos) else {
        val padding = Exp.TernaryExp(Exp.GtCmp(newSize, count), Exp.Sub(newSize, count, pos), Exp.IntLit(0), pos)
        val defaults = if (primitive == null) repeated(RuntimeTypeDomain.nullValue(), padding, null, pos)
            else PrimitiveArrayEmbedding.repeatFunction.toFuncApp(listOf(Exp.IntLit(0), padding), pos)
        Exp.SeqAppend(Exp.SeqTake(contents, newSize, pos), defaults, pos)
    }
    val copy = result.toLocalVarUse()
    addDeclaration(result.toLocalVarDecl(pos))
    addStatement { Stmt.New(copy, emptyList(), pos) }
    val predicate = primitive?.uniquePredicateAccess(copy) ?: GenericArrayEmbedding.uniquePredicateAccess(copy)
    val size = if (primitive == null) GenericArrayEmbedding.arraySize(copy, pos) else PrimitiveArrayEmbedding.arraySize(copy, pos)
    val storage = if (primitive == null) GenericArrayEmbedding.contentsField else contentsField
    addStatement { Stmt.Inhale(predicate, pos) }
    foldState?.acquire(this, OwnedPath(result))
    val initialized = Exp.And(
        size eq (newSize ?: count),
        Exp.Unfolding(predicate, copy.fieldAccess(storage, pos) eq elements, pos),
    )
    addStatement { Stmt.Inhale(initialized, pos) }
    return copy
}
