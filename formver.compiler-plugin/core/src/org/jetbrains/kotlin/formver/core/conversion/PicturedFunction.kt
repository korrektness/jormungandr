/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.core.domains.FieldMapDomain
import org.jetbrains.kotlin.formver.core.domains.PictureTreeDomain
import org.jetbrains.kotlin.formver.core.embeddings.callables.CompleteFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.Domain
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Position

/**
 * [path] leads to a value of [type]. With [needsPicture], the function reads the properties of this value or passes it to a
 * function that does.
 */
internal data class PicturedUse(val path: PicturedObjects.Path, val type: TypeEmbedding, val needsPicture: Boolean)

/** The search for what a function reads through its parameters in its [contract] and [body]. */
internal class PicturedFunction(val signature: CompleteFunctionSignature, contract: List<ExpEmbedding>, body: ExpEmbedding?) {
    private val nodes = (contract + listOfNotNull(body)).flatMap { it.subtree() }
    private val objects = PicturedObjects(signature.formalArgs.filter { !it.isUnique }.map { it.name }.toSet(), body)
    private val reads = sortedMapOf<Int, MutableMap<SymbolicName, FieldEmbedding>>()

    /** The positions of the parameters from which the function reads a held array or another object. */
    val trees = sortedSetOf<Int>()

    fun readsByParameter(): Map<Int, List<FieldEmbedding>> = reads.mapValues { it.value.values.toList() }

    /** Adds the reads of the function itself and those known of the [functions] it calls, and returns whether one is new. */
    fun addReads(functions: Map<SymbolicName, PicturedFunction>): Boolean = nodes.map { node ->
        val element = node.picturedRead() as? ElementRead
        when (node) {
            is FieldAccess -> node.sharedAccess == SharedAccess.COLUMN && add(node.receiver, listOf(node.field), needsTree = false)
            is FunctionCall -> functions[node.function.name]?.let { callee ->
                callee.readsByParameter().map { (index, fields) -> add(node.args[index], fields, index in callee.trees) }.any { it }
            } == true
            is MethodCall, is RepresentationObserverCall, is InvokeFunctionObject, is InlineCall, is PureCallbackApplication,
            is LemmaCall, is OpaqueExpression, is ObjectEquality -> false
            is WriteNode, is ForgetNode, is PlainNode ->
                element != null && add(element.parent, listOfNotNull(element.array.field), needsTree = true)
        }
    }.any { it }

    private fun add(through: ExpEmbedding, fields: List<FieldEmbedding>, needsTree: Boolean): Boolean {
        val path = objects.pathTo(through) ?: return false
        val index = signature.formalArgs.indexOfFirst { it.name == path.root }
        val isNew = index !in reads
        val known = reads.getOrPut(index, ::linkedMapOf)
        val newFields = (fields + path.reads.mapNotNull { it.field }).map { known.putIfAbsent(it.columnName, it) == null }.any { it }
        val newTree = (needsTree || path.reads.isNotEmpty()) && trees.add(index)
        return isNew || newFields || newTree
    }

    private val PicturedRead.field: FieldEmbedding?
        get() = when (this) {
            is PropertyRead -> field
            is ElementRead -> array.field
        }

    /** What the function reaches through its parameters, given the pictures that [functions] take. */
    fun uses(functions: Map<SymbolicName, PicturedFunction>): List<PicturedUse> = nodes.flatMap { node ->
        fun use(exp: ExpEmbedding, type: TypeEmbedding, needsPicture: Boolean = true) =
            objects.pathTo(exp)?.let { PicturedUse(it, type, needsPicture) }
        val element = node.picturedRead() as? ElementRead
        when (node) {
            is FieldAccess -> if (node.sharedAccess == SharedAccess.COLUMN) listOfNotNull(use(node.receiver, node.receiver.type)) else emptyList()
            is FunctionCall -> functions[node.function.name]?.readsByParameter()?.keys.orEmpty()
                .mapNotNull { use(node.args[it], node.function.formalArgs[it].type) }
            is MethodCall, is RepresentationObserverCall, is InvokeFunctionObject, is InlineCall, is PureCallbackApplication,
            is LemmaCall, is OpaqueExpression, is ObjectEquality -> emptyList()
            is WriteNode, is ForgetNode, is PlainNode -> if (element == null) emptyList()
                else listOfNotNull(use(element.parent, element.parent.type), use(node, node.type, needsPicture = false))
        }
    }
}

/** The types of the objects on the way to this value, from the one that the first read gives to the value itself. */
private fun PicturedUse.objectTypes(): List<TypeEmbedding> = path.reads.drop(1).map { it.parent.type } + type

private fun List<TypeEmbedding>.classes(): List<ClassTypeEmbedding> = mapNotNull { it.pretype as? ClassTypeEmbedding }.distinct()

/**
 * The elements of a held array of runtime type [type], which are in [column] and read as values of [readAs]. Those read as one
 * of the runtime types [childTypes] have trees. Without [declaresClass], an element may have another type than it is read as,
 * since a type argument that the program does not check gives that type.
 */
internal data class HeldElements(
    val type: Exp, val column: ElementColumn, val readAs: Set<TypeEmbedding> = emptySet(), val childTypes: Set<Exp> = emptySet(),
    val declaresClass: Boolean = false,
)

/**
 * What the trees of a program contain: the values of [fields], the [children] of an object with the runtime types that they
 * are read as, and the elements of held [arrays]. [owners] gives the runtime type of the objects that have a property.
 * [objects] are the classes of the objects that the functions read.
 */
internal class PictureTree private constructor(
    val fields: List<FieldEmbedding>,
    private val children: Map<PictureTreeDomain.Property, Set<Exp>>,
    private val arrays: Map<PictureTreeDomain.Property, HeldElements>,
    private val owners: Map<PictureTreeDomain.Property, Exp>,
    private val classes: List<Exp>,
    val objects: List<ClassTypeEmbedding>,
) {
    /** The columns of [arrays], with the types that their elements are read as. */
    val elements: Map<ElementColumn, Set<TypeEmbedding>> =
        arrays.values.groupBy { it.column }.mapValues { (_, held) -> held.flatMap { it.readAs }.toSet() }

    /** The getters of the `val`s through which a tree goes. */
    val fixedGetters: Set<SymbolicName> = (children.keys + arrays.keys).filterNot { it.isVar }.map { it.name }.toSet()

    /** This tree with the values of [added] and the elements of the arrays [held] too. */
    fun with(added: List<FieldEmbedding>, held: List<HeldRead>): PictureTree = PictureTree(
        (fields + added).distinctBy { it.columnName }, children,
        held.associate { it.stored to HeldElements(it.type, it.column) } + arrays, owners, classes, objects,
    )

    private val domain by lazy {
        PictureTreeDomain(
            fields.map { it.columnName }, elements.keys.map { it.columnName }, children.keys.toList(),
            arrays.map { (property, held) ->
                PictureTreeDomain.HeldArray(property, held.type, held.column.columnName, held.childTypes.isNotEmpty())
            },
            classes,
        )
    }

    val domains: List<Domain>
        get() = listOf(FieldMapDomain, domain)

    /** The tree of [root] in the state that [columns] describe. */
    fun of(root: Exp, columns: SharedColumns, pos: Position): Exp =
        domain.of(fields.map { columns.columnOf(it, pos) } + elements.keys.map { columns.elementColumn(it, pos) }, root, pos)

    /** That [holds] for the tree of each object that the root of [tree] refers to and that the functions read. */
    fun forChildren(tree: Exp, holds: (Exp) -> Exp): List<Exp> =
        children.flatMap { (property, types) -> types.map { PictureTreeDomain.forChild(tree, property.name, owners.getValue(property), it, holds) } } +
            arrays.flatMap { (property, held) ->
                held.childTypes.map { PictureTreeDomain.forElementChildren(tree, property.name, owners.getValue(property), it, held.declaresClass, holds) }
            }

    companion object {
        /** The trees of a program whose functions read [reads] through their parameters and reach objects by [uses]. */
        fun of(reads: Map<SymbolicName, Map<Int, List<FieldEmbedding>>>, uses: List<PicturedUse>): PictureTree {
            val pictured = uses.filter { it.needsPicture }
            val steps = pictured.flatMap { it.path.reads }
            val reached = pictured.filter { it.path.reads.isNotEmpty() }.flatMap { it.objectTypes() }.classes()
            return PictureTree(
                reads.values.flatMap { it.values.flatten() }.distinctBy { it.columnName },
                steps.filterIsInstance<PropertyRead>().groupBy({ it.property }, { it.type.runtimeType }).mapValues { it.value.toSet() },
                uses.flatMap { it.path.reads }.filterIsInstance<ElementRead>().groupBy { it.array.property }.mapValues { (property, reads) ->
                    HeldElements(
                        reads.first().array.type.runtimeType, reads.first().column, reads.map { it.type }.toSet(),
                        steps.filterIsInstance<ElementRead>().filter { it.array.property == property }.map { it.type.runtimeType }.toSet(),
                        reads.first().array.declaresElementClass,
                    )
                },
                steps.map { if (it is ElementRead) it.array else it as PropertyRead }.associate { it.property to it.owner },
                reached.map { it.runtimeType }.distinct(),
                (reached + pictured.flatMap { use -> use.path.reads.take(1).map { it.parent.type } + use.type }.classes()).distinct(),
            )
        }
    }
}
