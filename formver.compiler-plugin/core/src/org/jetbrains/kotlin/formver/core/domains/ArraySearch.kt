/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.domains

import org.jetbrains.kotlin.formver.core.domains.FixedEquality.Companion.lawfulEquals
import org.jetbrains.kotlin.formver.core.names.DomainAssociatedFuncName
import org.jetbrains.kotlin.formver.viper.ast.*
import org.jetbrains.kotlin.formver.viper.ast.Function

/** How the elements of a searched sequence are compared with the value that is searched for. */
sealed interface ArraySearch {
    /** The elements are the values of a primitive array. */
    data object Values : ArraySearch

    /** The elements are references, compared with `lawfulEquals` as they are stored. */
    data object References : ArraySearch

    /** As [References], for elements read as `typedCollectionElement(element, type)`. */
    data class CollectionElements(val type: Exp) : ArraySearch

    /** As [References], for elements read as `coerce(element, type)`, as those of a shared array are. */
    data class SharedElements(val type: Exp) : ArraySearch
}

/** The functions that give the least index of a value in the elements of an array, one for each way to compare them. */
class ArraySearches {
    private val searches = linkedMapOf<ArraySearch, Function>()

    val functions: Collection<Function>
        get() = searches.values

    /** The least index of [value] in [elements], or -1 when no element equals it. The array that holds [elements] has length [size]. */
    fun indexOf(search: ArraySearch, elements: Exp, size: Exp, value: Exp, pos: Position): Exp =
        searches.getOrPut(search) { search.function(searches.size) }.toFuncApp(listOf(elements, size, value), pos)

    private fun ArraySearch.function(n: Int): Function = FunctionBuilder.build(DomainAssociatedFuncName("arrayIndexOf$n")) {
        val elementType = if (this@function == ArraySearch.Values) Type.Int else Type.Ref
        val elements = argument(Type.Seq(elementType))
        val size = argument(Type.Int)
        val value = argument(elementType)
        val index = returns(Type.Int)
        fun found(position: Exp): Exp {
            val element = Exp.SeqIndex(elements, position)
            return when (val search = this@function) {
                ArraySearch.Values -> value eq element
                ArraySearch.References -> lawfulEquals(value, element)
                is ArraySearch.CollectionElements -> lawfulEquals(value, RuntimeTypeDomain.typedCollectionElement(element, search.type))
                is ArraySearch.SharedElements -> lawfulEquals(value, SharedStateDomain.coerce(element, search.type))
            }
        }
        precondition(Exp.SeqLength(elements) eq size)
        val absent = Exp.IntLit(-1)
        postcondition(index ge absent)
        postcondition(index lt size)
        postcondition((index ne absent) implies found(index))
        postcondition(Exp.forall(domainVar("position", Type.Int)) { position ->
            assumption { position ge Exp.IntLit(0) }
            assumption { position lt size }
            assumption { (index eq absent) or (position lt index) }
            simpleTrigger { Exp.SeqIndex(elements, position) }
            Exp.Not(found(position))
        })
    }
}
