/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.domains

import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain.Companion.isOf
import org.jetbrains.kotlin.formver.core.names.DomainName
import org.jetbrains.kotlin.formver.core.names.PictureTreeFunctionName
import org.jetbrains.kotlin.formver.core.names.QualifiedDomainFuncName
import org.jetbrains.kotlin.formver.core.names.UnqualifiedDomainFuncName
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.*

/**
 * `PictureTree`, what can be read from one object, its *root*, in one state. `tree(maps, elements, root)` is the tree in the
 * state where [columns] have the values `maps` and [elementColumns] the values `elements`. A tree gives the value of each
 * column on its root, the elements of each of [arrays] that the root holds, and the trees of the objects that
 * [childProperties] and the elements of these arrays refer to, as far as they are null or have one of the runtime types
 * [classes]. Every tree is the tree of some object in some state, and that of an element out of range is the tree of `null`.
 */
class PictureTreeDomain(
    private val columns: List<SymbolicName>,
    private val elementColumns: List<SymbolicName>,
    private val childProperties: List<Property>,
    private val arrays: List<HeldArray>,
    private val classes: List<Exp>,
) : BuiltinDomain(domainName) {
    /** A stored property. It has a column with the name [name] if it is a `var`, and a value that never changes otherwise. */
    data class Property(val name: SymbolicName, val isVar: Boolean)

    /** The array of runtime type [type] that [property] holds, whose elements are in [column]. */
    data class HeldArray(val property: Property, val type: Exp, val column: SymbolicName, val hasChildren: Boolean)

    companion object {
        private val domainName = DomainName("PictureTree")
        val treeType = Type.Domain(domainName)
        private val elements = Type.Seq(Type.Ref)

        private val p = domainVar("tree", treeType)
        private val n = domainVar("root", Type.Ref)
        private val t = domainVar("childType", RuntimeTypeDomain.RuntimeType)
        private val j = domainVar("position", Type.Int)

        private fun function(name: SymbolicName, args: List<Var>, result: Type) =
            DomainFunc(QualifiedDomainFuncName(domainName, name), domainName, args.map { it.decl() }, emptyList(), result, false)

        private val rootOf = function(UnqualifiedDomainFuncName("root"), listOf(p), Type.Ref)
        private fun valueFunction(column: SymbolicName) = function(column, listOf(p), Type.Ref)
        private fun fixedFunction(property: SymbolicName) =
            function(PictureTreeFunctionName("fixed", property), emptyList(), FieldMapDomain.mapType)
        private fun elementsFunction(array: SymbolicName) =
            function(PictureTreeFunctionName("elements", array), listOf(p), elements)
        private fun childFunction(property: SymbolicName) =
            function(PictureTreeFunctionName("child", property), listOf(p, t), treeType)
        private fun elementChildFunction(array: SymbolicName) =
            function(PictureTreeFunctionName("element", array), listOf(p, j, t), treeType)

        /** The object that [tree] is about. */
        fun root(tree: Exp, pos: Position = Position.NoPosition): Exp = rootOf.toFuncApp(listOf(tree), pos)

        /** The value of the property with [column] on the root of [tree]. */
        fun valueIn(tree: Exp, column: SymbolicName, pos: Position = Position.NoPosition): Exp =
            valueFunction(column).toFuncApp(listOf(tree), pos)

        /** The value of the `val` with [getter] on [receiver]. */
        fun fixedValue(getter: SymbolicName, receiver: Exp): Exp =
            FieldMapDomain.select(fixedFunction(getter).toFuncApp(emptyList()), receiver)

        /** The elements of the array that [array] holds on the root of [tree]. */
        fun elementsIn(tree: Exp, array: SymbolicName, pos: Position = Position.NoPosition): Exp =
            elementsFunction(array).toFuncApp(listOf(tree), pos)

        /**
         * That [holds] for the tree of the object that [property] has as a value of the runtime type [type] on the root of
         * [tree], if the root is an object of the runtime type [owner], which has the property.
         */
        fun forChild(tree: Exp, property: SymbolicName, owner: Exp, type: Exp, holds: (Exp) -> Exp): Exp =
            forTrees(listOf(t), child(tree, property, t.use()), listOf(root(tree) isOf owner, t.use() eq type), holds)

        /**
         * That [holds] for the tree of each element, as a value of the runtime type [type], of the array that [array] holds on
         * the root of [tree], if the root is an object of the runtime type [owner], which has the array. Unless [isTyped],
         * which says that every element has that type, this is about the elements that have it.
         */
        fun forElementChildren(tree: Exp, array: SymbolicName, owner: Exp, type: Exp, isTyped: Boolean, holds: (Exp) -> Exp): Exp {
            val elements = elementsIn(tree, array)
            val conditions = listOf(root(tree) isOf owner, t.use() eq type) + inRange(elements) +
                listOfNotNull((Exp.SeqIndex(elements, j.use()) isOf type).takeUnless { isTyped })
            return forTrees(listOf(j, t), elementChild(tree, array, j.use(), t.use()), conditions, holds)
        }

        private fun forTrees(bound: List<Var>, child: Exp, conditions: List<Exp>, holds: (Exp) -> Exp): Exp = Exp.Forall(
            bound.map { it.decl() }, listOf(Exp.Trigger(listOf(child))), implied(holds(child), conditions),
        )

        private fun inRange(elements: Exp): List<Exp> =
            listOf(Exp.LeCmp(Exp.IntLit(0), j.use()), Exp.LtCmp(j.use(), Exp.SeqLength(elements)))

        private fun implied(conclusion: Exp, conditions: List<Exp>): Exp =
            conditions.reduceOrNull { left, right -> Exp.And(left, right) }?.let { Exp.Implies(it, conclusion) } ?: conclusion

        /** The tree of the object that [property] has as a value of the runtime type [type] on the root of [tree]. */
        fun child(tree: Exp, property: SymbolicName, type: Exp, pos: Position = Position.NoPosition): Exp =
            childFunction(property).toFuncApp(listOf(tree, type), pos)

        /** The tree of element [index], as a value of the runtime type [type], of the array that [array] holds on the root of [tree]. */
        fun elementChild(tree: Exp, array: SymbolicName, index: Exp, type: Exp, pos: Position = Position.NoPosition): Exp =
            elementChildFunction(array).toFuncApp(listOf(tree, index, type), pos)
    }

    private val maps = columns.indices.map { domainVar("map$it", FieldMapDomain.mapType) }
    private val elementMaps = elementColumns.indices.map { domainVar("elements$it", ElementMapDomain.mapType) }
    private val state = maps + elementMaps
    private val make = function(UnqualifiedDomainFuncName("tree"), state + n, treeType)

    /** The tree of [root] in the state where the columns, in order, and then the columns for elements have the values [state]. */
    fun of(state: List<Exp>, root: Exp, pos: Position = Position.NoPosition): Exp = make.toFuncApp(state + root, pos)

    private fun treeOf(root: Exp) = of(state.map { it.use() }, root)

    private fun Property.storedOn(tree: Exp): Exp = if (isVar) valueIn(tree, name) else fixedValue(name, root(tree))

    private fun HeldArray.on(tree: Exp): Exp = SharedStateDomain.coerce(property.storedOn(tree), type)

    private fun Exp.hasTree(): Exp =
        classes.fold<Exp, Exp>(this eq RuntimeTypeDomain.nullValue()) { known, type -> Exp.Or(known, this isOf type) }

    override val typeVars: List<Type.TypeVar> = emptyList()
    override val functions: List<DomainFunc> = listOf(make, rootOf) + columns.map(::valueFunction) +
        (childProperties + arrays.map { it.property }).filterNot { it.isVar }.map { it.name }.distinct().map(::fixedFunction) +
        arrays.map { elementsFunction(it.property.name) } + childProperties.map { childFunction(it.name) } +
        arrays.filter { it.hasChildren }.map { elementChildFunction(it.property.name) }

    private fun quantified(variables: List<Var>, trigger: Exp, body: Exp): Exp =
        Exp.Forall(variables.map { it.decl() }, listOf(Exp.Trigger(listOf(trigger))), body)

    /** Given that [child] is the tree of [value] in the state of the tree it comes from, says so of the tree [whole] in a known state. */
    private fun AxiomListBuilder.childAxioms(
        name: String, bound: List<Var>, inRange: (Exp) -> List<Exp>, value: (Exp) -> Exp, child: (Exp) -> Exp,
    ) {
        axiom("${name}Root") {
            quantified(listOf(p) + bound, child(p.use()), implied(root(child(p.use())) eq value(p.use()), inRange(p.use())))
        }
        axiom("${name}State") {
            val whole = treeOf(n.use())
            quantified(
                state + n + bound, child(whole),
                implied(child(whole) eq treeOf(value(whole)), inRange(whole) + value(whole).hasTree()),
            )
        }
    }

    override val axioms: List<DomainAxiom> = AxiomListBuilder.build(this) {
        axiom("rootOfTree") { quantified(state + n, treeOf(n.use()), root(treeOf(n.use())) eq n.use()) }
        columns.zip(maps).forEachIndexed { index, (column, map) ->
            axiom("value$index") {
                val value = valueIn(treeOf(n.use()), column)
                quantified(state + n, value, value eq FieldMapDomain.select(map.use(), n.use()))
            }
        }
        arrays.forEachIndexed { index, array ->
            val elementsOf = { tree: Exp -> elementsIn(tree, array.property.name) }
            axiom("elementCount$index") {
                quantified(listOf(p), elementsOf(p.use()), Exp.SeqLength(elementsOf(p.use())) eq ElementMapDomain.arrayLength(array.on(p.use())))
            }
            axiom("elements$index") {
                val whole = treeOf(n.use())
                val map = elementMaps[elementColumns.indexOf(array.column)]
                quantified(state + n, elementsOf(whole), elementsOf(whole) eq ElementMapDomain.select(map.use(), array.on(whole)))
            }
            if (array.hasChildren) childAxioms(
                "element$index", listOf(j, t),
                inRange = { tree -> inRange(elementsOf(tree)) },
                value = { tree -> SharedStateDomain.coerce(Exp.SeqIndex(elementsOf(tree), j.use()), t.use()) },
                child = { tree -> elementChild(tree, array.property.name, j.use(), t.use()) },
            )
        }
        childProperties.forEachIndexed { index, property ->
            childAxioms(
                "child$index", listOf(t), inRange = { emptyList() },
                value = { tree -> SharedStateDomain.coerce(property.storedOn(tree), t.use()) },
                child = { tree -> child(tree, property.name, t.use()) },
            )
        }
    }
}
