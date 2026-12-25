package org.jetbrains.kotlin.formver.external.collections

import org.jetbrains.kotlin.formver.plugin.*

// Whether equals on value is known and never changes: null, a value compared by value, a Double or a Float, an instance of
// a class with identity equality, or of a data class whose components are vals of those other than Double and Float.
// Never provable for any other value.
@Pure internal fun hasFixedEquality(value: Any?): Boolean = TODO()

// Whether both values have fixed equality and value != other.
@Pure internal fun fixedUnequal(value: Any?, other: Any?): Boolean = TODO()

// Whether value == other is known to be false, as fixedUnequal, or because a component of two instances of data classes
// with a generated equals differs, whatever the equality of their other components.
@Pure internal fun knownUnequal(value: Any?, other: Any?): Boolean = TODO()

// Whether value == value is known to be true: a value with fixed equality or a generated equals.
@Pure internal fun equalsItself(value: Any?): Boolean = TODO()

@ExternalSpec("kotlin.collections.List")
internal interface ListModel<out E> : CollectionModel<E> {
    @Law @Pure @Unique fun iterationElements(): Boolean =
        iterationSequence().size == size && forAll<Int> { i ->
            (i >= 0 && i < iterationSequence().size && i < size) implies (iterationSequence()[i] === get(i))
        }

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-collection/size.html: number of elements.
    @Pure @get:Unique override val size: Int

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-collection/is-empty.html: true iff empty.
    @Pure @Unique override fun isEmpty(): Boolean
    @SpecOf("isEmpty") @Unique fun emptySpec() {
        postconditions<Boolean> { result -> result == (size == 0) }
    }

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-collection/contains.html: membership.
    @Pure @Unique fun contains(element: @UnsafeVariance E): Boolean
    @SpecOf("contains") @Unique fun containsSpec(element: @UnsafeVariance E) {
        postconditions<Boolean> { result ->
            hasFixedEquality(element) implies (result == exists<Int> { i -> i >= 0 && i < size && element == get(i) })
            forAll<Int> { i -> (hasFixedEquality(element) && i >= 0 && i < size && get(i) === element) implies result }
        }
    }

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-list/get.html: element at the index; bounds are [0, size).
    @Pure @Unique operator fun get(index: Int): E
    @SpecOf("get") @Unique fun getSpec(index: Int) {
        preconditions { index >= 0 && index < size }
    }

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-list/index-of.html: first index, or -1 if absent.
    @Pure @Unique fun indexOf(element: @UnsafeVariance E): Int
    @SpecOf("indexOf") @Unique fun indexSpec(element: @UnsafeVariance E) {
        postconditions<Int> { result ->
            result >= -1 && result < size
            hasFixedEquality(element) implies ((result == -1) == !contains(element))
            (hasFixedEquality(element) && result >= 0) implies (element == get(result))
            forAll<Int> { i -> (hasFixedEquality(element) && i >= 0 && i < result) implies (element != get(i)) }
        }
    }

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-list/sub-list.html: view of [fromIndex, toIndex);
    // throws outside 0 <= fromIndex <= toIndex <= size.
    @Unique @Borrowed fun subList(fromIndex: Int, toIndex: Int): ListModel<E>
    @SpecOf("subList") @Unique @Borrowed fun subListSpec(fromIndex: Int, toIndex: Int) {
        preconditions { fromIndex >= 0 && fromIndex <= toIndex && toIndex <= size }
        postconditions<ListModel<E>> {
            size == old(size)
            forAll<Int> { i -> (i >= 0 && i < size) implies (get(i) === old(get(i))) }
        }
    }

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-list/iterator.html: iterator over the elements
    // in index order.
    @Unique @Borrowed operator fun iterator(): @Unique IteratorModel<E>
    @SpecOf("iterator") @Unique @Borrowed fun iteratorSpec() {
        postconditions<@Unique IteratorModel<E>> { result ->
            size == old(size)
            forAll<Int> { i -> (i >= 0 && i < size) implies (get(i) === old(get(i))) }
            result.remaining().size == size
            forAll<Int> { i -> (i >= 0 && i < size) implies (result.remaining()[i] === get(i)) }
        }
    }
}

@ExternalSpec("kotlin.collections.Iterator")
internal interface IteratorModel<out T> {
    @GhostObserver @Pure @Unique fun remaining(): IterationSequence<T> = ghostObserver()

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-iterator/has-next.html: whether an element remains.
    @Pure @Unique operator fun hasNext(): Boolean
    @SpecOf("hasNext") @Unique fun hasNextSpec() {
        postconditions<Boolean> { result -> result == (remaining().size > 0) }
    }

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-iterator/next.html: the next element; throws
    // when none remains.
    @Unique @Borrowed operator fun next(): T
    @SpecOf("next") @Unique @Borrowed fun nextSpec() {
        preconditions { remaining().size > 0 }
        postconditions<T> { result ->
            result === old(remaining()[0])
            remaining().size == old(remaining().size) - 1
            forAll<Int> { i ->
                (i >= 1 && i < old(remaining().size)) implies (remaining()[i - 1] === old(remaining()[i]))
            }
        }
    }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/to-list.html: new list of the elements in iteration
// order.
@ExternalFunction("kotlin.collections.toList")
internal fun <T> (@Unique @Borrowed IterableModel<T>).toListModel(): @Unique ListModel<T> = TODO()
@SpecOf("toListModel") internal fun <T> (@Unique @Borrowed IterableModel<T>).toListSpec() {
    postconditions<@Unique ListModel<T>> { result ->
        iterationSequence().size == old(iterationSequence().size)
        forAll<Int> { i ->
            (i >= 0 && i < iterationSequence().size) implies (iterationSequence()[i] === old(iterationSequence()[i]))
        }
        result.size == iterationSequence().size
        forAll<Int> { i -> (i >= 0 && i < result.size) implies (result[i] === iterationSequence()[i]) }
    }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/plus.html: new list of the elements followed by
// element.
@ExternalFunction("kotlin.collections.plus")
internal fun <T> (@Unique @Borrowed CollectionModel<T>).plusElementModel(element: T): @Unique ListModel<T> = TODO()
@SpecOf("plusElementModel") internal fun <T> (@Unique @Borrowed CollectionModel<T>).plusElementSpec(element: T) {
    postconditions<@Unique ListModel<T>> { result ->
        size == old(size)
        iterationSequence().size == old(iterationSequence().size)
        forAll<Int> { i ->
            (i >= 0 && i < iterationSequence().size) implies (iterationSequence()[i] === old(iterationSequence()[i]))
        }
        result.size.toLong() == size.toLong() + 1L
        result[size] === element
        forAll<Int> { i ->
            (i >= 0 && i < size && i < iterationSequence().size) implies (result[i] === iterationSequence()[i])
        }
    }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/plus.html: new list of the elements followed by
// those of elements.
@ExternalFunction("kotlin.collections.plus")
internal fun <T> (@Unique @Borrowed CollectionModel<T>).plusAllModel(elements: Iterable<T>): @Unique ListModel<T> = TODO()
@SpecOf("plusAllModel") internal fun <T> (@Unique @Borrowed CollectionModel<T>).plusAllSpec(elements: Iterable<T>) {
    postconditions<@Unique ListModel<T>> { result ->
        size == old(size)
        iterationSequence().size == old(iterationSequence().size)
        forAll<Int> { i ->
            (i >= 0 && i < iterationSequence().size) implies (iterationSequence()[i] === old(iterationSequence()[i]))
        }
        result.size >= size
        forAll<Int> { i ->
            (i >= 0 && i < size && i < iterationSequence().size) implies (result[i] === iterationSequence()[i])
        }
    }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/join-to-string.html: the elements joined with the
// separator between prefix and postfix; reads the receiver only.
@ExternalFunction("kotlin.collections.joinToString")
internal fun <T> (@Unique @Borrowed IterableModel<T>).joinToStringModel(
    separator: CharSequence, prefix: CharSequence, postfix: CharSequence, limit: Int, truncated: CharSequence,
    transform: ((T) -> CharSequence)?,
): String = TODO()
@SpecOf("joinToStringModel") internal fun <T> (@Unique @Borrowed IterableModel<T>).joinToStringSpec(
    separator: CharSequence, prefix: CharSequence, postfix: CharSequence, limit: Int, truncated: CharSequence,
    transform: ((T) -> CharSequence)?,
) {
    postconditions<String> {
        iterationSequence().size == old(iterationSequence().size)
        forAll<Int> { i ->
            (i >= 0 && i < iterationSequence().size) implies (iterationSequence()[i] === old(iterationSequence()[i]))
        }
    }
}

@ExternalFunction("kotlin.collections.map")
internal fun <T, R> (@Unique @Borrowed IterableModel<T>).mapModel(transform: (T) -> R): @Unique ListModel<R> = TODO()

@ExternalFunction("kotlin.collections.mapNotNull")
internal fun <T, R : Any> (@Unique @Borrowed IterableModel<T>).mapNotNullModel(transform: (T) -> R?): @Unique ListModel<R> = TODO()

@ExternalFunction("kotlin.collections.filterNot")
internal fun <T> (@Unique @Borrowed IterableModel<T>).filterNotModel(predicate: (T) -> Boolean): @Unique ListModel<T> = TODO()

@ExternalFunction("kotlin.collections.filter")
internal fun <T> (@Unique @Borrowed IterableModel<T>).filterModel(predicate: (T) -> Boolean): @Unique ListModel<T> = TODO()

@ExternalSpec("kotlin.collections.MutableList")
internal interface MutableListModel<E> : ListModel<E> {
    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-mutable-list/add.html: append and return true.
    @Unique @Borrowed fun add(element: E): Boolean
    @SpecOf("add") @Unique @Borrowed fun addSpec(element: E) {
        postconditions<Boolean> { result ->
            result == true
            size.toLong() == old(size).toLong() + 1L
            get(old(size)) === element
            forAll<Int> { i -> (i >= 0 && i < old(size)) implies (get(i) === old(get(i))) }
        }
    }

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-mutable-list/add.html: insert at index, shifting the following elements right.
    @Unique @Borrowed fun add(index: Int, element: E)
    @SpecOf("add") @Unique @Borrowed fun insertSpec(index: Int, element: E) {
        preconditions { index >= 0 && index <= size }
        postconditions<Unit> {
            size.toLong() == old(size).toLong() + 1L
            get(index) === element
            forAll<Int> { i ->
                (i >= 0 && i < size && i != index) implies
                    (get(i) === if (i < index) old(get(i)) else old(get(i - 1)))
            }
        }
    }

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-mutable-list/set.html: replace, returning the previous element.
    @Unique @Borrowed operator fun set(index: Int, element: E): E
    @SpecOf("set") @Unique @Borrowed fun setSpec(index: Int, element: E) {
        preconditions { index >= 0 && index < size }
        postconditions<E> { result ->
            result === old(get(index))
            size == old(size)
            get(index) === element
            forAll<Int> { i -> (i >= 0 && i < size && i != index) implies (get(i) === old(get(i))) }
        }
    }

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-mutable-list/remove.html: remove the first occurrence, returning whether it was present.
    @Unique @Borrowed fun remove(element: E): Boolean
    @SpecOf("remove") @Unique @Borrowed fun removeSpec(element: E) {
        postconditions<Boolean> { result ->
            hasFixedEquality(element) implies (result == old(contains(element)))
            size == old(size) - if (result) 1 else 0
            forAll<Int> { i ->
                (hasFixedEquality(element) && i >= 0 && i < size) implies
                    (get(i) === if (result && i >= old(indexOf(element))) old(get(i + 1)) else old(get(i)))
            }
        }
    }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/list-of.html: empty read-only list.
@ExternalFunction("kotlin.collections.listOf")
internal fun <T> emptyListModel(): @Unique ListModel<T> = TODO()
@SpecOf("emptyListModel") internal fun <T> emptyListSpec() {
    postconditions<@Unique ListModel<T>> { result -> result.size == 0 }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/empty-list.html: empty read-only list.
@ExternalFunction("kotlin.collections.emptyList")
internal fun <T> emptyListFunctionModel(): @Unique ListModel<T> = TODO()
@SpecOf("emptyListFunctionModel") internal fun <T> emptyListFunctionSpec() {
    postconditions<@Unique ListModel<T>> { result -> result.size == 0 }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/list-of.html: read-only singleton.
@ExternalFunction("kotlin.collections.listOf")
internal fun <T> singletonListModel(element: T): @Unique ListModel<T> = TODO()
@SpecOf("singletonListModel") internal fun <T> singletonListSpec(element: T) {
    postconditions<@Unique ListModel<T>> { result -> result.size == 1; result[0] === element }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/list-of.html: read-only list of the elements.
@ExternalFunction("kotlin.collections.listOf")
internal fun <T> listOfModel(vararg elements: T): @Unique ListModel<T> = TODO()
@SpecOf("listOfModel") internal fun <T> listOfSpec(vararg elements: T) {
    postconditions<@Unique ListModel<T>> { result -> result.size == elements.size }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/list-of-not-null.html: the element alone, or an empty
// list for null.
@ExternalFunction("kotlin.collections.listOfNotNull")
internal fun <T : Any> singletonListOfNotNullModel(element: T?): @Unique ListModel<T> = TODO()
@SpecOf("singletonListOfNotNullModel") internal fun <T : Any> singletonListOfNotNullSpec(element: T?) {
    postconditions<@Unique ListModel<T>> { result ->
        result.size == if (element == null) 0 else 1
        (element != null && result.size == 1) implies (result[0] === element)
    }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/list-of-not-null.html: read-only list of the non-null
// elements.
@ExternalFunction("kotlin.collections.listOfNotNull")
internal fun <T : Any> listOfNotNullModel(vararg elements: T?): @Unique ListModel<T> = TODO()
@SpecOf("listOfNotNullModel") internal fun <T : Any> listOfNotNullSpec(vararg elements: T?) {
    postconditions<@Unique ListModel<T>> { result -> result.size <= elements.size }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/mutable-list-of.html: new empty mutable list.
@ExternalFunction("kotlin.collections.mutableListOf")
internal fun <T> emptyMutableListModel(): @Unique MutableListModel<T> = TODO()
@SpecOf("emptyMutableListModel") internal fun <T> emptyMutableListSpec() {
    postconditions<@Unique MutableListModel<T>> { result -> result.size == 0 }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/last-index.html: index of the last element, -1 when
// empty.
@ExternalProperty("kotlin.collections.lastIndex")
@Pure internal val <T> (@Unique @Borrowed ListModel<T>).lastIndexModel: Int
    get() = TODO()
@SpecOf("lastIndexModel") internal fun <T> (@Unique @Borrowed ListModel<T>).lastIndexSpec() {
    postconditions<Int> { result -> result == size - 1 }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/indices.html: the range of valid indices.
@ExternalProperty("kotlin.collections.indices")
@Pure internal val (@Unique @Borrowed CollectionModel<*>).indicesModel: IntRange
    get() = TODO()

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/is-not-empty.html: true iff not empty.
@ExternalFunction("kotlin.collections.isNotEmpty")
@Pure internal fun <T> (@Unique @Borrowed CollectionModel<T>).isNotEmptyModel(): Boolean = TODO()
@SpecOf("isNotEmptyModel") internal fun <T> (@Unique @Borrowed CollectionModel<T>).isNotEmptySpec() {
    postconditions<Boolean> { result -> result == (size > 0) }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/count.html: number of elements.
@ExternalFunction("kotlin.collections.count")
@Pure internal fun <T> (@Unique @Borrowed CollectionModel<T>).countModel(): Int = TODO()
@SpecOf("countModel") internal fun <T> (@Unique @Borrowed CollectionModel<T>).countSpec() {
    postconditions<Int> { result -> result == size }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/first.html: first element; throws when empty.
@ExternalFunction("kotlin.collections.first")
@Pure internal fun <T> (@Unique @Borrowed ListModel<T>).firstModel(): T = TODO()
@SpecOf("firstModel") internal fun <T> (@Unique @Borrowed ListModel<T>).firstSpec() {
    preconditions { size > 0 }
    postconditions<T> { result -> result == get(0) }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/last.html: last element; throws when empty.
@ExternalFunction("kotlin.collections.last")
@Pure internal fun <T> (@Unique @Borrowed ListModel<T>).lastModel(): T = TODO()
@SpecOf("lastModel") internal fun <T> (@Unique @Borrowed ListModel<T>).lastSpec() {
    preconditions { size > 0 }
    postconditions<T> { result -> result == get(size - 1) }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/single.html: the only element; throws unless there
// is exactly one.
@ExternalFunction("kotlin.collections.single")
@Pure internal fun <T> (@Unique @Borrowed ListModel<T>).singleModel(): T = TODO()
@SpecOf("singleModel") internal fun <T> (@Unique @Borrowed ListModel<T>).singleSpec() {
    preconditions { size == 1 }
    postconditions<T> { result -> result == get(0) }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/element-at.html: element at the index; bounds are
// [0, size).
@ExternalFunction("kotlin.collections.elementAt")
@Pure internal fun <T> (@Unique @Borrowed ListModel<T>).elementAtModel(index: Int): T = TODO()
@SpecOf("elementAtModel") internal fun <T> (@Unique @Borrowed ListModel<T>).elementAtSpec(index: Int) {
    preconditions { index >= 0 && index < size }
    postconditions<T> { result -> result == get(index) }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/first-or-null.html: first element, null when empty.
@ExternalFunction("kotlin.collections.firstOrNull")
@Pure internal fun <T> (@Unique @Borrowed ListModel<T>).firstOrNullModel(): T? = TODO()
@SpecOf("firstOrNullModel") internal fun <T> (@Unique @Borrowed ListModel<T>).firstOrNullSpec() {
    postconditions<T?> { result ->
        (size == 0) implies (result == null)
        (size > 0) implies (result == get(0))
    }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/last-or-null.html: last element, null when empty.
@ExternalFunction("kotlin.collections.lastOrNull")
@Pure internal fun <T> (@Unique @Borrowed ListModel<T>).lastOrNullModel(): T? = TODO()
@SpecOf("lastOrNullModel") internal fun <T> (@Unique @Borrowed ListModel<T>).lastOrNullSpec() {
    postconditions<T?> { result ->
        (size == 0) implies (result == null)
        (size > 0) implies (result == get(size - 1))
    }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/single-or-null.html: the only element, null unless
// there is exactly one.
@ExternalFunction("kotlin.collections.singleOrNull")
@Pure internal fun <T> (@Unique @Borrowed ListModel<T>).singleOrNullModel(): T? = TODO()
@SpecOf("singleOrNullModel") internal fun <T> (@Unique @Borrowed ListModel<T>).singleOrNullSpec() {
    postconditions<T?> { result ->
        (size != 1) implies (result == null)
        (size == 1) implies (result == get(0))
    }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/get-or-null.html: element at the index, null outside
// [0, size).
@ExternalFunction("kotlin.collections.getOrNull")
@Pure internal fun <T> (@Unique @Borrowed ListModel<T>).getOrNullModel(index: Int): T? = TODO()
@SpecOf("getOrNullModel") internal fun <T> (@Unique @Borrowed ListModel<T>).getOrNullSpec(index: Int) {
    postconditions<T?> { result ->
        (index < 0 || index >= size) implies (result == null)
        (index >= 0 && index < size) implies (result == get(index))
    }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/element-at-or-null.html: element at the index, null
// outside [0, size).
@ExternalFunction("kotlin.collections.elementAtOrNull")
@Pure internal fun <T> (@Unique @Borrowed ListModel<T>).elementAtOrNullModel(index: Int): T? = TODO()
@SpecOf("elementAtOrNullModel") internal fun <T> (@Unique @Borrowed ListModel<T>).elementAtOrNullSpec(index: Int) {
    postconditions<T?> { result ->
        (index < 0 || index >= size) implies (result == null)
        (index >= 0 && index < size) implies (result == get(index))
    }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/or-empty.html: the receiver, or an empty list for
// null.
@ExternalFunction("kotlin.collections.orEmpty")
internal fun <T> (@Unique ListModel<T>?).orEmptyModel(): @Unique ListModel<T> = TODO()
@SpecOf("orEmptyModel") internal fun <T> (@Unique ListModel<T>?).orEmptySpec() {
    postconditions<@Unique ListModel<T>> { result -> (this == null) implies (result.size == 0) }
}
