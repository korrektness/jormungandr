/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.core.domains.FieldMapDomain
import org.jetbrains.kotlin.formver.core.domains.PictureTreeDomain
import org.jetbrains.kotlin.formver.core.embeddings.callables.CompleteFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.FieldAccess
import org.jetbrains.kotlin.formver.core.embeddings.expression.FunctionCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.subtree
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
        when {
            node is FieldAccess -> node.sharedAccess == SharedAccess.COLUMN && add(node.receiver, listOf(node.field), needsTree = false)
            node is FunctionCall -> functions[node.function.name]?.let { callee ->
                callee.readsByParameter().map { (index, fields) -> add(node.args[index], fields, index in callee.trees) }.any { it }
            } == true
            element != null -> add(element.parent, listOfNotNull(element.array.field), needsTree = true)
            else -> false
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
        when {
            node is FieldAccess && node.sharedAccess == SharedAccess.COLUMN -> listOfNotNull(use(node.receiver, node.receiver.type))
            node is FunctionCall && node.function.name in functions -> functions.getValue(node.function.name).readsByParameter().keys
                .mapNotNull { use(node.args[it], node.function.formalArgs[it].type) }
            element != null -> listOfNotNull(use(element.parent, element.parent.type), use(node, node.type, needsPicture = false))
            else -> emptyList()
        }
    }
}

/** The types of the objects on the way to this value, from the one that the first read gives to the value itself. */
private fun PicturedUse.objectTypes(): List<TypeEmbedding> = path.reads.drop(1).map { it.parent.type } + type

/** What the trees of a program contain: the values of [fields], the [children] of an object, and the elements of held [arrays]. */
internal class PictureTree private constructor(
    val fields: List<FieldEmbedding>,
    private val children: List<PropertyRead>,
    private val arrays: Map<PictureTreeDomain.Property, List<ElementRead>>,
    private val arraysWithChildren: Set<PictureTreeDomain.Property>,
    private val classes: List<Exp>,
) {
    /** The columns of [arrays], with the types that their elements are read as. */
    val elements: Map<ElementColumn, Set<TypeEmbedding>> =
        arrays.values.flatten().groupBy { it.column }.mapValues { (_, reads) -> reads.map { it.type }.toSet() }

    /** The getters of the `val`s through which a tree goes. */
    val fixedGetters: Set<SymbolicName> = (children.map { it.property } + arrays.keys).filterNot { it.isVar }.map { it.name }.toSet()

    /** This tree with the values of [added] too. */
    fun withFields(added: List<FieldEmbedding>): PictureTree =
        PictureTree((fields + added).distinctBy { it.columnName }, children, arrays, arraysWithChildren, classes)

    private val domain by lazy {
        PictureTreeDomain(
            fields.map { it.columnName }, elements.keys.map { it.columnName }, children.map { it.property },
            arrays.map { (property, reads) ->
                val read = reads.first()
                PictureTreeDomain.HeldArray(property, read.array.type.runtimeType, read.column.columnName, property in arraysWithChildren)
            },
            classes,
        )
    }

    val domains: List<Domain>
        get() = listOf(FieldMapDomain, domain)

    /** The tree of [root] in the state that [columns] describe. */
    fun of(root: Exp, columns: SharedColumns, pos: Position): Exp =
        domain.of(fields.map { columns.columnOf(it, pos) } + elements.keys.map { columns.elementColumn(it, pos) }, root, pos)

    companion object {
        /** The trees of a program whose functions read [reads] through their parameters and reach objects by [uses]. */
        fun of(reads: Map<SymbolicName, Map<Int, List<FieldEmbedding>>>, uses: List<PicturedUse>): PictureTree {
            val pictured = uses.filter { it.needsPicture && it.path.reads.isNotEmpty() }
            val steps = pictured.flatMap { it.path.reads }
            return PictureTree(
                reads.values.flatMap { it.values.flatten() }.distinctBy { it.columnName },
                steps.filterIsInstance<PropertyRead>().distinctBy { it.property },
                uses.flatMap { it.path.reads }.filterIsInstance<ElementRead>().groupBy { it.array.property },
                steps.filterIsInstance<ElementRead>().map { it.array.property }.toSet(),
                pictured.flatMap { it.objectTypes() }.mapNotNull { (it.pretype as? ClassTypeEmbedding)?.runtimeType }.distinct(),
            )
        }
    }
}
