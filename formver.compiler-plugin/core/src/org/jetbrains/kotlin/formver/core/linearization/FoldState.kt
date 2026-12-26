/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.linearization

import org.jetbrains.kotlin.formver.core.conversion.ElementColumn
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.formver.common.*
import org.jetbrains.kotlin.formver.core.purity.conversionOwnershipPath
import org.jetbrains.kotlin.formver.core.asPosition
import org.jetbrains.kotlin.formver.core.conversion.TypeResolver
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain
import org.jetbrains.kotlin.formver.intrinsics.plugin.ArrayBulk
import org.jetbrains.kotlin.formver.core.embeddings.properties.PathStep
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.NestedPredicates
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeInvariantEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.GenericArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.contentsField
import org.jetbrains.kotlin.formver.core.embeddings.types.isArray
import org.jetbrains.kotlin.formver.core.embeddings.types.withAccessRole
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.asInfo
import org.jetbrains.kotlin.formver.core.names.sourceSpelling
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Stmt
import org.jetbrains.kotlin.formver.viper.ast.eq

/**
 * A path the fold state can track: a root variable followed by `@Unique` properties.
 */
typealias OwnedPath = FoldPath<VariableEmbedding, PathStep>

/** The shape of an owned root's predicate where the uniqueness checker finds the root `Unique`. */
typealias OwnedShape = RootShape<VariableEmbedding, PathStep>

/** An object that an expression may denote: the one that [path] held at [point], a point of [FoldState.point]. */
data class DenotedObject(val path: OwnedPath, val point: Int)

/**
 * The owned path this expression reads, or `null` when it is not a variable followed by reads of `@Unique` properties.
 * A `StringBuilder` update returns its receiver, so it reads its receiver's path, an [PrimitiveArrayInit] reads its array's,
 * and an [InlineCall] whose callee returns `@Unique` reads its return variable.
 */
fun ExpEmbedding.ownedPath(): OwnedPath? = when (val exp = ignoringCastsAndMetaNodes()) {
    is VariableEmbedding -> if (exp.viewSource != null) exp.viewOf else OwnedPath(exp)
    is StringBuilderUpdate -> exp.builder.ownedPath()
    is ArrayBulkUpdate -> if (exp.kind == ArrayBulk.CopyInto) exp.destination.ownedPath() else exp.result?.ownedPath()
    is PrimitiveArrayInit -> exp.array.ownedPath()
    is CollectionListAllocation -> exp.result.ownedPath()
    is UnconstrainedOwnedValue -> exp.result.ownedPath()
    is InlineCall -> if (exp.returnsUnique) OwnedPath(exp.returnVariable) else null
    is PrimitiveFieldAccess -> if (exp.field.isUnique) exp.inner.ownedPath()?.plus(exp.field) else null
    is FieldAccess -> if (exp.field.isUnique) exp.receiver.ownedPath()?.plus(exp.field) else null
    is UniqueValAccess -> exp.receiver.ownedPath()?.plus(exp.step)
    is FunctionCall, is RepresentationObserverCall, is Invocation, is PureCallbackApplication,
    is LemmaCall, is OpaqueExpression, is ObjectEquality -> null
    is Assign, is BindOwnedField -> null
    is ForgetNode, is PlainNode -> null
}

/** The state of a [FoldState] at a program point, for joining at labels and branch merges. */
typealias FoldSnapshot = FoldTrie.Snapshot<VariableEmbedding, PathStep, ClassTypeEmbedding, KtSourceElement?>

/**
 * Raised when the linearized code needs a unique predicate that the fold state does not hold.
 * The converter reports it as a conversion error.
 */
class FoldStateException(source: KtSourceElement?, val condition: FoldOwnershipCondition) :
    SnaktException(source, FailureToFirRenderer.message(unsupportedOwnershipFailure(source, condition)), null)

fun OwnedPath.toConversionPath(): ConversionOwnershipPath = checkNotNull(root.conversionOwnershipPath()).copy(
    members = fields.map { ConversionOwnershipPath.Member(it.symbol, it.spelling) },
)

/** [this] as the Kotlin source writes it, in backticks. */
fun OwnedPath.render(): String = FailureToFirRenderer.ownershipPath(toConversionPath())

private fun Absence<VariableEmbedding, PathStep, KtSourceElement?>.toCondition(): OwnershipAbsence = when (this) {
    Absence.NeverHeld -> OwnershipAbsence(OwnershipAbsenceReason.NEVER_HELD)
    is Absence.Released -> OwnershipAbsence(OwnershipAbsenceReason.CONSUMED, site = site)
    is Absence.Moved -> OwnershipAbsence(OwnershipAbsenceReason.MOVED, target.toConversionPath(), site)
    is Absence.Forgotten -> OwnershipAbsence(OwnershipAbsenceReason.JOINED, site = site)
    is Absence.Framed -> OwnershipAbsence(OwnershipAbsenceReason.FRAMED, site = site)
}

fun FoldFailure<VariableEmbedding, PathStep, ClassTypeEmbedding, KtSourceElement?>.toCondition(): FoldOwnershipCondition =
    when (this) {
        is FoldFailure.NotHeld -> FoldOwnershipCondition(FoldOwnershipRule.NOT_HELD,
            path.toConversionPath(), absent.toConversionPath(), why.toCondition())
        is FoldFailure.HoleBelow -> FoldOwnershipCondition(FoldOwnershipRule.HOLE_BELOW,
            path.toConversionPath(), hole.toConversionPath(), why.toCondition())
        is FoldFailure.NotASupertype -> FoldOwnershipCondition(FoldOwnershipRule.NOT_SUPERTYPE,
            path.toConversionPath(), typeName = cls.name.sourceSpelling)
    }

/**
 * The [FoldTrie] of the owned paths of a method body, emitting its folds and unfolds as Viper statements.
 *
 * Roots are keyed by variable name and fields by field name. Only paths whose static type is a class that is not
 * `@Manual` are tracked. Each operation is the [FoldTrie] operation of the same name.
 */
class FoldState(private val typeResolver: TypeResolver) {
    private val trie = FoldTrie<VariableEmbedding, PathStep, ClassTypeEmbedding, KtSourceElement?>(object : FoldHierarchy<VariableEmbedding, PathStep, ClassTypeEmbedding> {
        override fun rootClass(root: VariableEmbedding) = trackedClass(root.type)
        override fun fieldClass(field: PathStep) = trackedClass(field.type)
        override fun chainTo(cls: ClassTypeEmbedding, field: PathStep) =
            typeResolver.hierarchyPathTo(cls, field).toList()

        override fun chainBelow(cls: ClassTypeEmbedding, target: ClassTypeEmbedding): List<ClassTypeEmbedding>? {
            val chain = mutableListOf<ClassTypeEmbedding>()
            var current = cls
            while (current != target) {
                chain += current
                if (target in typeResolver.lookupSuperTypes(current.name)) return chain
                current = typeResolver.superClass(current) ?: return null
            }
            return chain
        }

        override fun rootKey(root: VariableEmbedding): Any = root.name
        override fun fieldKey(field: PathStep): Any = field.name
    })

    /** The class of the predicate a path of [type] holds, `null` when such a path is not tracked. */
    fun trackedClass(type: TypeEmbedding): ClassTypeEmbedding? =
        (type.pretype as? ClassTypeEmbedding)?.takeUnless { with(typeResolver) { it.isManual } }

    /** Whether a callee reads and writes the argument of [formal] as an object that it does not own. */
    fun lendsShared(formal: VariableEmbedding): Boolean = !formal.isUnique || trackedClass(formal.type) == null

    /** An event that may give an object another path. */
    private sealed interface Move {
        /** The object at [path] left it for a path that this does not tell. */
        data class Away(val path: OwnedPath) : Move

        /**
         * A callee borrowed [paths], and may have moved an object below one of them to a path below another, or with [returnsOwned]
         * returned it to the function.
         */
        data class Among(val paths: List<OwnedPath>, val returnsOwned: Boolean) : Move

        /** Other code took the objects at [paths] as shared ones, and may keep them. */
        data class Shared(val paths: List<OwnedPath>) : Move

        /** The function stored another object at [path]. */
        data class Replaced(val path: OwnedPath) : Move
    }

    /**
     * The moves in the code linearized so far. An index into it is a point in that code. Merges do not undo a move, since the object
     * may have moved on one way to the merge.
     */
    private val moves = mutableListOf<Move>()

    /** The point where each root last took an object. */
    private val gains = mutableMapOf<SymbolicName, Int>()

    private val captures = mutableMapOf<SymbolicName, List<DenotedObject>>()
    private val varargElements = mutableMapOf<SymbolicName, List<DenotedObject>>()

    /** Records the objects stored as elements of the vararg array at [variable]. */
    fun captureVarargElements(variable: VariableEmbedding, objects: List<DenotedObject>) {
        if (objects.isNotEmpty()) varargElements[variable.name] = objects
    }

    /** The objects stored as elements of the vararg array at [variable]. */
    fun capturedVarargElements(variable: VariableEmbedding): List<DenotedObject> = varargElements[variable.name].orEmpty()

    /** Records a transfer of an object that [objects] denote but whose predicate is not tracked at its source anymore. */
    fun recordUnheldTransfer(objects: List<DenotedObject>) {
        for ((path) in objects) {
            if (hasHeld(path.root) && !holds(path)) moves += Move.Away(path)
        }
    }

    /** The current point, for [placesAfterMove]. */
    fun point(): Int = moves.size

    /** Records that the temporary [variable] captures [objects], which their paths go on holding. */
    fun capture(variable: VariableEmbedding, objects: List<DenotedObject>) {
        captures[variable.name] = objects
    }

    /** The objects that the value at [path] may be when its root is a temporary that captures an operand. */
    fun capturedAt(path: OwnedPath): List<DenotedObject> = captures[path.root.name].orEmpty().map { (captured, point) ->
        DenotedObject(path.fields.fold(captured) { parent, step -> parent + step }, point)
    }

    /**
     * The paths that may hold [denoted], or an object below it, now that the function may have moved it since its path was read, or
     * `null` when it has not. A move out of a variable counts from where the variable last took an object, since an operand that is a
     * variable is read where it is used.
     */
    fun placesAfterMove(denoted: DenotedObject): List<OwnedPath>? {
        val path = denoted.path
        if (path.fields.isEmpty() && variableLost(path)) return heldRoots()
        val places = mutableListOf<OwnedPath>()
        for (move in moves.drop(denoted.point)) when (move) {
            is Move.Away -> if ((places + path).any { it.overlaps(move.path) }) return heldRoots()
            is Move.Among -> if (move.paths.any { lent -> path.isBelow(lent) || places.any { it.overlaps(lent) } }) {
                if (move.returnsOwned) return heldRoots()
                places += move.paths
            }
            is Move.Shared, is Move.Replaced -> {}
        }
        return places.takeIf { it.isNotEmpty() }?.plus(path)
    }

    /**
     * Whether the object of [denoted] may have another owner now, because the function or a callee that borrowed it moved it since its
     * path was read. An object that a callee took without owning it has no owner.
     */
    fun mayHaveOtherOwner(denoted: DenotedObject): Boolean {
        val path = denoted.path
        if (path.fields.isEmpty()) {
            if (holds(path) && (gains[path.root.name] ?: 0) <= denoted.point) return false
            if (hasHeld(path.root) && !holds(path) && variableLost(path)) return true
        }
        return moves.drop(denoted.point).any { move ->
            when (move) {
                is Move.Away -> path.startsWith(move.path)
                is Move.Among -> move.paths.any { path.isBelow(it) }
                is Move.Shared, is Move.Replaced -> false
            }
        }
    }

    /** Records that other code took [objects] as shared ones and may keep them, whether or not one path names each. */
    fun share(objects: List<DenotedObject>) {
        if (objects.isNotEmpty()) moves += Move.Shared(objects.map { it.path })
    }

    /** Whether other code may have kept the object of [denoted], or a part of it, as a shared one since its path was read. */
    fun mayBeShared(denoted: DenotedObject): Boolean = moves.drop(denoted.point).any { move ->
        move is Move.Shared && move.paths.any { it.overlaps(denoted.path) }
    }

    /** Records that the function stored an object at [path]. */
    fun replace(path: OwnedPath) {
        moves += Move.Replaced(path)
    }

    /** Whether the function may have stored another object at the path of [denoted], or above it, since that path was read. */
    fun isReplaced(denoted: DenotedObject): Boolean =
        moves.drop(denoted.point).any { it is Move.Replaced && denoted.path.startsWith(it.path) }

    /** Whether the variable [path] has given up its object, or a part of it, since it last took one. */
    private fun variableLost(path: OwnedPath): Boolean =
        trie.hasHole(path) || moves.drop(gains[path.root.name] ?: 0).any { it is Move.Away && it.path.sameAs(path) }

    /** Records that a callee borrowed [paths], and with [returnsOwned] may have returned an object below them to the function. */
    fun lend(paths: List<OwnedPath>, returnsOwned: Boolean = false) {
        if (paths.isNotEmpty()) moves += Move.Among(paths, returnsOwned)
    }

    private fun OwnedPath.overlaps(other: OwnedPath): Boolean = startsWith(other) || other.startsWith(this)

    private fun OwnedPath.startsWith(prefix: OwnedPath): Boolean =
        root.name == prefix.root.name && fields.size >= prefix.fields.size &&
            prefix.fields.indices.all { fields[it].name == prefix.fields[it].name }

    private fun OwnedPath.sameAs(other: OwnedPath): Boolean = fields.size == other.fields.size && startsWith(other)

    private fun OwnedPath.isBelow(other: OwnedPath): Boolean = fields.size > other.fields.size && startsWith(other)

    private fun gain(path: OwnedPath) {
        if (path.fields.isEmpty()) gains[path.root.name] = point()
    }

    fun acquire(ctx: LinearizationContext, path: OwnedPath) {
        gain(path)
        trie.acquire(ctx.foldSink(), path)
    }

    fun acquireConstruction(ctx: LinearizationContext, path: OwnedPath, cls: ClassTypeEmbedding) {
        trie.acquireOpen(ctx.foldSink(), path, generateSequence(cls, typeResolver::superClass).toList())
    }

    fun holds(path: OwnedPath): Boolean = trie.holds(path)

    /** Whether the function owns the array [path]. */
    fun holdsArray(path: OwnedPath): Boolean = typeOf(path).isArray && holds(path)

    fun kill() = trie.kill()

    /**
     * Folds [path] where other code is about to reach it as a shared object, if the function may have broken a class law
     * that such code assumes. A constructor establishes the laws of its object where it first exposes it.
     */
    fun establishLaws(ctx: LinearizationContext, path: OwnedPath) {
        if (holds(path) && !isConstructionRoot(path) && trie.hasOpen(path, typeResolver::hasSharedLaws)) close(ctx, path)
    }

    /** Gives up [path], from here on an object the function does not own and other code may keep. */
    fun release(ctx: LinearizationContext, path: OwnedPath) {
        moves += Move.Shared(listOf(path))
        vacate(ctx, path)
    }

    /**
     * Holds nothing at [path] any longer. An array keeps its elements, and neither it nor a list or iterator of the library has
     * properties to forget.
     */
    fun vacate(ctx: LinearizationContext, path: OwnedPath) {
        establishLaws(ctx, path)
        if (trackedClass(path) != null && holds(path)) {
            if (typeOf(path).isArray) shareElements(ctx, path)
            else if (!sharesNothing(path)) ctx.forgetForOwned()
            if (path.fields.isEmpty()) ctx.assumeNew(path.root.toViperExp(ctx))
        }
        trie.release(ctx.foldSink(), path)
    }

    /** The return variables of the bodies whose caller does not own the result. */
    private val sharedResults = mutableSetOf<SymbolicName>()

    /** Makes every `return` that stores in [result] give up the value where it returns. */
    fun shareResult(result: VariableEmbedding) {
        sharedResults += result.name
    }

    /** Whether [result] was given to [shareResult]. */
    fun sharesResult(result: VariableEmbedding): Boolean = result.name in sharedResults

    /** Gives up what [path] held before a shared value was stored in it. */
    fun releaseOverwritten(ctx: LinearizationContext, path: OwnedPath) {
        val hasProperties = !typeOf(path).isArray && !sharesNothing(path)
        if (trackedClass(path) != null && hasProperties && holds(path)) ctx.forgetForOwned()
        trie.release(ctx.foldSink(), path)
    }

    /**
     * Makes unknown what the shared state says about the objects at [shared], which the function owned and which are now
     * read as shared. An array has only its elements there, and a list or iterator of the library nothing; for another object,
     * or an array in a variable that is out of scope, the whole shared state is forgotten.
     */
    fun forgetShared(ctx: LinearizationContext, shared: List<OwnedPath>) {
        val paths = shared.filterNot(::sharesNothing)
        if (paths.any { !hasOnlySharedElements(it) || !ctx.isInScope(it.root) }) return ctx.forgetForOwned()
        if (paths.isNotEmpty()) ctx.markSharedOwned()
        for (path in paths) {
            val primitive = PrimitiveArrayEmbedding.of(typeOf(path).pretype)
            val column = ElementColumn(primitive)
            if (!typeResolver.sharedColumns.tracksElements(column)) continue
            val place = ctx.placeOf(path)
            ctx.addGuarded(place) { asBlock { forgetSharedElements(place.exp, column) } }
        }
    }

    /**
     * Whether the shared state is right about the object at [path] and about what a `@Pure` call may read from it, although the
     * function owned it: it is a list or iterator of the library, whose elements are shared.
     */
    fun sharesNothing(path: OwnedPath): Boolean = typeResolver.isModelledSequence(typeOf(path))

    /** Whether [path] is an array that no object holds and of whose elements no class law reads the column. */
    private fun hasOnlySharedElements(path: OwnedPath): Boolean =
        typeOf(path).isArray && path.fields.isEmpty() && (path.root as? FirVariableEmbedding)?.isHeld != true &&
            !typeResolver.sharedColumns.isLawBound(ElementColumn(PrimitiveArrayEmbedding.of(typeOf(path).pretype)))

    /** Gives the column for the elements of its class what the held array [path] contains. Does nothing for another path or without such a column. */
    fun shareElements(ctx: LinearizationContext, path: OwnedPath) = withContents(ctx, path) { place, contents, column ->
        writeSharedContents(place, contents, column)
    }

    /**
     * Gives the column for held arrays what the held array [path] contains, for code that reads it from there. When a
     * class law reads the column, also assumes that [holder], or else the object before the last field of [path], holds it.
     */
    fun shareHeldElements(ctx: LinearizationContext, path: OwnedPath, holder: Exp? = null) =
        withContents(ctx, path, held = true) { place, contents, column ->
            writeSharedContents(place, contents, column)
            val columns = typeResolver.sharedColumns
            if (holder == null && columns.isLawBound(column) && path.fields.isNotEmpty()) {
                val owner = path.fields.dropLast(1).fold(OwnedPath(path.root)) { parent, step -> parent + step }
                val pos = source.asPosition
                addStatement { Stmt.Inhale(columns.holderOf(place, pos) eq placeOf(owner).exp, pos) }
            }
        }

    /** Assumes that the held array [path], which was lent as a shared one, contains what the column for the elements of its class says. */
    fun reclaimElements(ctx: LinearizationContext, path: OwnedPath) = withContents(ctx, path) { place, contents, column ->
        val shared = sharedContents(place, column)
        addStatement { Stmt.Inhale(contents eq shared, source.asPosition) }
    }

    private fun withContents(
        ctx: LinearizationContext, path: OwnedPath, held: Boolean = false,
        action: LinearizationContext.(array: Exp, contents: Exp, column: ElementColumn) -> Unit,
    ) {
        val primitive = PrimitiveArrayEmbedding.of(typeOf(path).pretype)
        val column = ElementColumn(primitive, held)
        if (!typeOf(path).isArray || !typeResolver.sharedColumns.tracksElements(column) || !holds(path)) return
        openOwn(ctx, path)
        val place = ctx.placeOf(path)
        val contents = place.exp.fieldAccess(if (primitive == null) GenericArrayEmbedding.contentsField else contentsField, ctx.source.asPosition)
        if (place.guards.isEmpty()) ctx.action(place.exp, contents, column)
        else ctx.addGuarded(place) { asBlock { action(place.exp, contents, column) } }
        close(ctx, path)
    }

    /**
     * Gives up [path], which a call took for [formal]. The call has already left every shared property as its postcondition says.
     * A callee that owns the object may have stored it in another argument.
     */
    fun releaseToCallee(ctx: LinearizationContext, path: OwnedPath, formal: VariableEmbedding) {
        if (!lendsShared(formal)) moves += Move.Away(path)
        trie.release(ctx.foldSink(), path)
    }

    private fun typeOf(path: OwnedPath) = path.fields.lastOrNull()?.type ?: path.root.type

    private fun trackedClass(path: OwnedPath) = trackedClass(typeOf(path))

    /** Whether the function may own [path]: it holds the predicate, or the path runs through an untracked `@Manual` class. */
    fun mayOwn(path: OwnedPath): Boolean = holds(path) || (listOf(path.root.type) + path.fields.map { it.type }).any { type ->
        with(typeResolver) { (type.pretype as? ClassTypeEmbedding)?.isManual == true }
    }

    fun heldRoots(): List<OwnedPath> = trie.heldRoots()

    /** Whether [root] holds a predicate or has held one. */
    fun hasHeld(root: VariableEmbedding): Boolean = trie.hasHeld(root)

    /** Whether the predicate of [root] was moved to another path and [root] holds none since. */
    fun isMoved(root: VariableEmbedding): Boolean = trie.isMoved(root)

    fun open(ctx: LinearizationContext, path: OwnedPath, field: PathStep) = trie.open(ctx.foldSink(), path, field)

    fun openOwn(ctx: LinearizationContext, path: OwnedPath) = trie.openOwn(ctx.foldSink(), path)

    fun close(ctx: LinearizationContext, path: OwnedPath) = trie.close(ctx.foldSink(), path)

    fun isConstructionRoot(path: OwnedPath): Boolean = trie.isConstructing(path)

    fun isConstructing(path: OwnedPath, cls: ClassTypeEmbedding): Boolean = trie.isConstructing(path, cls)

    fun establishConstruction(ctx: LinearizationContext, path: OwnedPath, cls: ClassTypeEmbedding) {
        if (isConstructing(path, cls)) trie.establishConstruction(ctx.foldSink(), path, cls)
    }

    fun refresh(ctx: LinearizationContext, path: OwnedPath) {
        if (isConstructionRoot(path)) trie.refreshConstruction(ctx.foldSink(), path)
        else trie.refresh(ctx.foldSink(), path)
    }

    fun expose(ctx: LinearizationContext, path: OwnedPath, cls: ClassTypeEmbedding) {
        val own = trackedClass(path.fields.lastOrNull()?.type ?: path.root.type) ?: return
        if (own != cls && typeResolver.isFamilyView(cls)) {
            trie.expose(ctx.foldSink(), path, own)
            transferFamily(ctx, own, cls, path)
            release(ctx, path)
        } else {
            trie.expose(ctx.foldSink(), path, cls)
        }
    }

    fun refreshRetained(ctx: LinearizationContext, path: OwnedPath) = trie.refreshRetained(ctx.foldSink(), path)

    /** Returns the presentation lent to [cls], forgetting the concrete footprint across the call. */
    fun restoreBorrowed(ctx: LinearizationContext, path: OwnedPath, cls: ClassTypeEmbedding?) {
        val own = trackedClass(path.fields.lastOrNull()?.type ?: path.root.type) ?: return
        if (cls != null && own != cls && typeResolver.isFamilyView(cls)) {
            restoreFamily(ctx, own, cls, path)
            acquire(ctx, path)
        } else refreshRetained(ctx, path)
    }

    fun restoreFamily(ctx: LinearizationContext, own: ClassTypeEmbedding, family: ClassTypeEmbedding, value: OwnedPath) {
        val method = typeResolver.familyRestore(own, family)
        val place = ctx.placeOf(value)
        ctx.addGuarded(place) { method.toMethodCall(listOf(place.exp), emptyList(), ctx.source.asPosition) }
    }

    fun tidy(ctx: LinearizationContext, path: OwnedPath) = trie.tidy(ctx.foldSink(), path)

    /**
     * Moves what [src] holds to [dst]. An object at a place without a tracked class is read and written as a shared one,
     * so a move to such a place gives up [src].
     */
    fun transfer(ctx: LinearizationContext, src: OwnedPath, dst: OwnedPath) {
        val from = trackedClass(src.fields.lastOrNull()?.type ?: src.root.type)
        val to = trackedClass(dst.fields.lastOrNull()?.type ?: dst.root.type)
        if (to == null) return release(ctx, src)
        moves += Move.Away(src)
        gain(dst)
        val changesPresentation = from != to && typeResolver.isFamilyView(to)
        if (from != null && changesPresentation) {
            trie.expose(ctx.foldSink(), src, from)
            transferFamily(ctx, from, to, dst)
            vacate(ctx, src)
            acquire(ctx, dst)
        } else {
            trie.transfer(ctx.foldSink(), src, dst)
        }
    }

    fun transferFamily(
        ctx: LinearizationContext,
        from: ClassTypeEmbedding,
        to: ClassTypeEmbedding,
        value: OwnedPath,
    ) {
        if (!typeResolver.isSubtype(from, to)) throw FoldStateException(ctx.source, FoldOwnershipCondition(FoldOwnershipRule.DOWNCAST, typeName = to.name.sourceSpelling))
        val method = typeResolver.familyTransfer(from, to).method
        val place = ctx.placeOf(value)
        ctx.addGuarded(place) { method.toMethodCall(listOf(place.exp), emptyList(), ctx.source.asPosition) }
    }

    fun normalize(ctx: LinearizationContext) = trie.normalize(ctx.foldSink())

    fun normalizeTo(ctx: LinearizationContext, shapes: List<OwnedShape>) = trie.normalizeTo(ctx.foldSink(), shapes)

    fun mergeShapes(
        a: FoldSnapshot,
        b: FoldSnapshot,
    ) = trie.mergeShapes(a, b)

    fun snapshot() = trie.snapshot()

    fun restore(snapshot: FoldSnapshot) =
        trie.restore(snapshot)

    fun join(ctx: LinearizationContext, a: FoldSnapshot, b: FoldSnapshot) = trie.join(a, b, ctx.source)

    /** A construct a jump can leave: [labels] are placed inside it, and [leave] runs on the state of a jump out of it. */
    private data class Scope(val labels: Set<SymbolicName>, val leave: (LinearizationContext) -> Unit)

    /** The scopes the code being linearized is in, innermost last. */
    private val scopes = ArrayDeque<Scope>()

    /** Runs [action] inside a scope whose labels are [labels], so that a jump to another label first runs [leave]. */
    fun <T> withinScope(labels: Set<SymbolicName>, leave: (LinearizationContext) -> Unit, action: () -> T): T {
        scopes.addLast(Scope(labels, leave))
        try {
            return action()
        } finally {
            scopes.removeLast()
        }
    }

    /** Jumps to [label], leaving the scopes that do not contain it, innermost first. */
    fun jumpTo(ctx: LinearizationContext, label: SymbolicName) {
        scopes.asReversed().takeWhile { label !in it.labels }.forEach { it.leave(ctx) }
        trie.jumpTo(ctx.foldSink(), label)
    }

    fun enterLoop(
        ctx: LinearizationContext,
        headLabel: SymbolicName,
        head: List<OwnedShape>,
        framed: List<OwnedShape>,
        exitLabel: SymbolicName,
        exit: List<OwnedShape>,
    ): List<OwnedShape> = trie.enterLoop(ctx.foldSink(), headLabel, head, framed, exitLabel, exit)

    fun leaveLoop(exitLabel: SymbolicName) = trie.leaveLoop(exitLabel)

    /** The variables in [locals] go out of scope at [label]. */
    fun endAt(label: SymbolicName, locals: List<VariableEmbedding>) = trie.endAt(label, locals)

    fun arriveAt(ctx: LinearizationContext, label: SymbolicName) = trie.arriveAt(ctx.foldSink(), label)

    /**
     * The permissions [shape] holds, as an assertion: the root's predicate when it is folded, and otherwise the bodies
     * of the unfolded predicates, with the nested predicates of open children replaced in the same way and those of
     * holes left out. Nullable paths are guarded by their non-nullness.
     */
    fun permission(shape: OwnedShape): ExpEmbedding? {
        val held = trie.describe<TypeInvariantEmbedding>(
            shape,
            folded = { path, cls -> cls.uniquePredicateAccessInvariant(typeResolver).withAccessRole(path.loopHeadRole()) },
            open = { path, _, opened, children -> OpenedPredicates(path, opened, children) },
        ) ?: return null
        return shape.root.type.flags.adjustInvariant(held).fillHole(shape.root)
    }

    /** The bodies of the predicates of [opened], the static class first, with [children] standing for their fields. */
    private inner class OpenedPredicates(
        private val path: OwnedPath,
        private val opened: List<ClassTypeEmbedding>,
        children: List<Pair<PathStep, TypeInvariantEmbedding?>>,
    ) : TypeInvariantEmbedding {
        private val children = children.associate { (field, held) -> field.name to held }

        override fun fillHole(exp: ExpEmbedding): ExpEmbedding = bodyOf(opened.first(), exp)

        private fun bodyOf(cls: ClassTypeEmbedding, exp: ExpEmbedding): ExpEmbedding =
            with(typeResolver) {
                cls.uniquePredicateBody(exp, object : NestedPredicates {
                    override fun ofField(step: PathStep, access: TypeInvariantEmbedding) =
                        if (step.name in children) children[step.name]
                        else access.withAccessRole((path + step).loopHeadRole())

                    override fun isSuperclassOpen(type: ClassTypeEmbedding): Boolean = type in opened

                    override fun ofSuperType(type: ClassTypeEmbedding, access: TypeInvariantEmbedding) =
                        if (type in opened) TypeInvariantEmbedding { bodyOf(type, it) }
                        else access.withAccessRole(path.loopHeadRole())
                }, includeRepresentationFacts = !isConstructing(path, cls))
            }
    }
}

private fun OwnedPath.loopHeadRole() = SourceRole.Ownership(render(), SourceRole.Ownership.Site.LoopHead)

private fun LinearizationContext.foldSink() =
    object : FoldSink<VariableEmbedding, PathStep, ClassTypeEmbedding, KtSourceElement?> {
        override fun unfold(path: OwnedPath, cls: ClassTypeEmbedding) {
            val place = placeOf(path)
            val info = SourceRole.Ownership(path.render(), SourceRole.Ownership.Site.Unfold).asInfo
            addGuarded(place) { Stmt.Unfold(hierarchyPredicateAccess(place.exp, cls, source, info), source.asPosition, info) }
        }

        override fun fold(path: OwnedPath, cls: ClassTypeEmbedding) {
            val place = placeOf(path)
            // Report an invariant violation separately from a missing ownership resource.
            for ((law, assertion) in typeResolver.classLawAssertions(cls, place.exp)) {
                val proof = SourceRole.Proof(KotlinCondition.ProofClause.CLASS_LAW, law, subject = path.render()).asInfo
                addGuarded(place) { Stmt.Assert(assertion, source.asPosition, proof) }
            }
            val info = SourceRole.Ownership(path.render(), SourceRole.Ownership.Site.Fold).asInfo
            addGuarded(place) { Stmt.Fold(hierarchyPredicateAccess(place.exp, cls, source, info), source.asPosition, info) }
        }

        override fun refresh(path: OwnedPath, cls: ClassTypeEmbedding) {
            val place = placeOf(path)
            val pos = source.asPosition
            val info = SourceRole.Ownership(path.render(), SourceRole.Ownership.Site.Havoc).asInfo
            val access = place.guards.foldRight<Exp, Exp>(hierarchyPredicateAccess(place.exp, cls, source, info)) { guard, inner ->
                Exp.Implies(guard, inner, pos)
            }
            addStatement { Stmt.Exhale(access, pos, info) }
            addStatement { Stmt.Inhale(access, pos) }
        }

        override fun refreshOwn(path: OwnedPath, cls: ClassTypeEmbedding) {
            val place = placeOf(path)
            val pos = source.asPosition
            val withoutSuperTypes = object : NestedPredicates {
                override fun ofSuperType(type: ClassTypeEmbedding, access: TypeInvariantEmbedding) = null
            }
            val body = with(typeResolver) { cls.uniquePredicateBody(embeddingOf(path), withoutSuperTypes,
                includeRepresentationFacts = foldState?.isConstructing(path, cls) != true) }
                .pureToViper(toBuiltin = true, typeResolver, source)
            val held = place.guards.foldRight(body) { guard, inner -> Exp.Implies(guard, inner, pos) }
            addStatement { Stmt.Exhale(held, pos, SourceRole.Ownership(path.render(), SourceRole.Ownership.Site.Havoc).asInfo) }
            addStatement { Stmt.Inhale(held, pos) }
        }

        override fun forgotten(path: OwnedPath) {
            foldState?.forgetShared(this@foldSink, listOf(path))
        }

        override val site: KtSourceElement? get() = source

        override fun fail(failure: FoldFailure<VariableEmbedding, PathStep, ClassTypeEmbedding, KtSourceElement?>): Nothing =
            throw FoldStateException(source, failure.toCondition())
    }

/**
 * A tracked path as Viper reads it. [guards] say that each nullable prefix of the path, the path itself included, is
 * not `null`, outermost first.
 */
private data class Place(val exp: Exp, val guards: List<Exp>)

private fun LinearizationContext.guardsOf(exp: Exp, type: TypeEmbedding): List<Exp> =
    if (type.isNullable) listOf(Exp.NeCmp(exp, RuntimeTypeDomain.nullValue(pos = source.asPosition), source.asPosition))
    else emptyList()

private fun LinearizationContext.placeOf(path: OwnedPath): Place {
    val rootExp = path.root.toViperExp(this)
    return path.fields.fold(Place(rootExp, guardsOf(rootExp, path.root.type))) { parent, step ->
        val exp = step.valueOf(parent.exp, source.asPosition)
        Place(exp, parent.guards + guardsOf(exp, step.type))
    }
}

/** The expression reading [path]. */
private fun embeddingOf(path: OwnedPath): ExpEmbedding =
    path.fields.fold<PathStep, ExpEmbedding>(path.root) { receiver, step -> step.valueOf(receiver) }

/** Add the statement [buildStmt] builds, nested in one `if` per guard of [place]. */
private fun LinearizationContext.addGuarded(place: Place, buildStmt: LinearizationContext.() -> Stmt) =
    addStatement {
        place.guards.foldRight(buildStmt()) { guard, inner ->
            Stmt.If(guard, Stmt.Seqn(listOf(inner)), Stmt.Seqn(), source.asPosition)
        }
    }

/**
 * Linearize the arms [thenArm] and [elseArm] of a branch into blocks, each starting from the current fold state, and
 * end both in the shapes they merge into: a root stays held when both arms hold it, with every hole either arm has.
 * The fold state afterwards is that of the merge.
 */
fun LinearizationContext.branchBlocks(
    thenArm: LinearizationContext.() -> Unit,
    elseArm: LinearizationContext.() -> Unit,
): Pair<Stmt.Seqn, Stmt.Seqn> {
    val state = foldState ?: return asBlock(thenArm) to asBlock(elseArm)
    state.normalize(this)
    val entry = state.snapshot()
    val (thenBody, thenEnd) = armBlock(state, entry, thenArm)
    val (elseBody, elseEnd) = armBlock(state, entry, elseArm)
    val shapes = state.mergeShapes(thenEnd, elseEnd) ?: return thenBody to elseBody
    val (thenBlock, thenMerged) = mergedBlock(state, thenBody, thenEnd, shapes)
    val (elseBlock, elseMerged) = mergedBlock(state, elseBody, elseEnd, shapes)
    state.restore(state.join(this, thenMerged, elseMerged))
    return thenBlock to elseBlock
}

/** The block of [arm] linearized from [entry], ending normalized, and the fold state at its end. */
private fun LinearizationContext.armBlock(
    state: FoldState,
    entry: FoldSnapshot,
    arm: LinearizationContext.() -> Unit,
): Pair<Stmt.Seqn, FoldSnapshot> {
    state.restore(entry)
    val block = asBlock {
        arm()
        state.normalize(this)
    }
    return block to state.snapshot()
}

/** [block], which ends in [end], followed by what brings it to [shapes], and the fold state after that. */
private fun LinearizationContext.mergedBlock(
    state: FoldState,
    block: Stmt.Seqn,
    end: FoldSnapshot,
    shapes: List<OwnedShape>,
): Pair<Stmt.Seqn, FoldSnapshot> {
    state.restore(end)
    val tail = asContinuation(block) { state.normalizeTo(this, shapes) }
    val merged = Stmt.Seqn(block.stmts + tail.stmts, block.scopedSeqnDeclarations + tail.scopedSeqnDeclarations)
    return merged to state.snapshot()
}
