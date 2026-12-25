package org.jetbrains.kotlin.formver.external.collections

import org.jetbrains.kotlin.formver.plugin.*

@ExternalFunction("kotlin.collections.map")
internal fun <K, V, R> (@Unique @Borrowed MapModel<out K, V>).mapEntriesModel(transform: (EntryModel<K, V>) -> R): @Unique ListModel<R> = TODO()

@ExternalSpec("kotlin.collections.Set")
internal interface SetModel<out E> : CollectionModel<E> {
    @Law @Pure @Unique fun iterationSize(): Boolean = iterationSequence().size == size
    @Law @Pure @Unique fun distinctElements(): Boolean = forAll<Int> { i ->
        triggers(iterationSequence()[i])
        forAll<Int> { j ->
            triggers(iterationSequence()[j])
            (i >= 0 && i < iterationSequence().size && j >= 0 && j < iterationSequence().size && i < j &&
                hasFixedEquality(iterationSequence()[i]) && hasFixedEquality(iterationSequence()[j])) implies
                (iterationSequence()[i] != iterationSequence()[j])
        }
    }

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-set/size.html: number of elements.
    @Pure @get:Unique override val size: Int

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-set/is-empty.html: true iff empty.
    @Pure @Unique override fun isEmpty(): Boolean
    @SpecOf("isEmpty") @Unique fun emptySpec() {
        postconditions<Boolean> { result -> result == (size == 0) }
    }

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-set/contains.html: membership.
    @Pure @Unique fun contains(element: @UnsafeVariance E): Boolean
    @SpecOf("contains") @Unique fun containsSpec(element: @UnsafeVariance E) {
        postconditions<Boolean> { result ->
            hasFixedEquality(element) implies (result == exists<Int> { i -> i >= 0 && i < iterationSequence().size && element == iterationSequence()[i] })
            (hasFixedEquality(element) && element in iterationSequence()) implies result
        }
    }
}

@ExternalSpec("kotlin.collections.MutableSet")
internal interface MutableSetModel<E> : SetModel<E> {
    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-mutable-set/add.html: insert if absent, returning whether inserted.
    @Unique @Borrowed fun add(element: E): Boolean
    @SpecOf("add") @Unique @Borrowed fun addSpec(element: E) {
        postconditions<Boolean> { result ->
            hasFixedEquality(element) implies (result == !old(contains(element)))
            hasFixedEquality(element) implies (contains(element))
            size.toLong() == old(size).toLong() + if (result) 1L else 0L
            forAll<E> { e ->
                triggers(contains(e))
                fixedUnequal(e, element) implies (contains(e) == old(contains(e)))
            }
        }
    }

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-mutable-set/clear.html: remove every element.
    @Unique @Borrowed fun clear()
    @SpecOf("clear") @Unique @Borrowed fun clearSpec() {
        postconditions<Unit> { size == 0 }
    }

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-mutable-set/remove.html: remove if present, returning whether removed.
    @Unique @Borrowed fun remove(element: E): Boolean
    @SpecOf("remove") @Unique @Borrowed fun removeSpec(element: E) {
        postconditions<Boolean> { result ->
            hasFixedEquality(element) implies (result == old(contains(element)))
            hasFixedEquality(element) implies (!contains(element))
            size == old(size) - if (result) 1 else 0
            forAll<E> { e ->
                triggers(contains(e))
                fixedUnequal(e, element) implies (contains(e) == old(contains(e)))
            }
        }
    }
}

@ExternalSpec("kotlin.collections.Map")
internal interface MapModel<K, out V> {
    @GhostObserver @Pure @Unique fun keysSequence(): IterationSequence<K> = ghostObserver()
    @GhostObserver @Pure @Unique fun valuesSequence(): IterationSequence<V> = ghostObserver()
    @GhostObserver @Pure @Unique fun entriesSequence(): IterationSequence<EntryModel<K, V>> = ghostObserver()
    @GhostObserver @Pure @Unique fun iterationSequence(): IterationSequence<EntryModel<K, V>> = ghostObserver()
    @SpecOf("iterationSequence") @Unique fun iterationSpec() {
        postconditions<IterationSequence<EntryModel<K, V>>> { result ->
            result === entriesSequence()
            forAll<Int> { i ->
                triggers(result[i])
                (i >= 0 && i < result.size && i < valuesSequence().size) implies (result[i].value === valuesSequence()[i])
            }
        }
    }
    @Law @Pure @Unique fun iterationSize(): Boolean =
        keysSequence().size == size && valuesSequence().size == size && entriesSequence().size == size
    @Law @Pure @Unique fun iterationKeys(): Boolean = forAll<Int> { i ->
        triggers(entriesSequence()[i])
        (i >= 0 && i < keysSequence().size && i < entriesSequence().size) implies (entriesSequence()[i].key === keysSequence()[i])
    }
    @Law @Pure @Unique fun iterationValues(): Boolean = forAll<Int> { i ->
        triggers(valuesSequence()[i])
        (i >= 0 && i < keysSequence().size && i < valuesSequence().size && hasFixedEquality(keysSequence()[i])) implies
            (valuesSequence()[i] === get(keysSequence()[i]))
    }
    @Law @Pure @Unique fun distinctKeys(): Boolean = forAll<Int> { i ->
        triggers(keysSequence()[i])
        forAll<Int> { j ->
            triggers(keysSequence()[j])
            (i >= 0 && i < keysSequence().size && j >= 0 && j < keysSequence().size && i < j &&
                hasFixedEquality(keysSequence()[i]) && hasFixedEquality(keysSequence()[j])) implies
                (keysSequence()[i] != keysSequence()[j])
        }
    }

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-map/size.html: number of key/value pairs.
    @Pure @get:Unique val size: Int
    @Law @Pure @Unique fun nonnegativeSize(): Boolean = size >= 0

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-map/is-empty.html: true iff empty.
    @Pure @Unique fun isEmpty(): Boolean
    @SpecOf("isEmpty") @Unique fun emptySpec() {
        postconditions<Boolean> { result -> result == (size == 0) }
    }

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-map/contains-key.html: whether the key is present.
    @Pure @Unique fun containsKey(key: K): Boolean
    @SpecOf("containsKey") @Unique fun keySpec(key: K) {
        postconditions<Boolean> { result ->
            hasFixedEquality(key) implies (result == exists<Int> { i -> i >= 0 && i < keysSequence().size && key == keysSequence()[i] })
            (hasFixedEquality(key) && key in keysSequence()) implies result
        }
    }

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-map/contains-value.html: whether any key maps to the value.
    @Pure @Unique fun containsValue(value: @UnsafeVariance V): Boolean
    @SpecOf("containsValue") @Unique fun valueSpec(value: @UnsafeVariance V) {
        postconditions<Boolean> { result ->
            result == exists<Int> { i -> i >= 0 && i < valuesSequence().size && value == valuesSequence()[i] }
        }
    }

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-map/get.html: mapped value or null; null can also be a mapped value.
    @Pure @Unique operator fun get(key: K): V?
    @SpecOf("get") @Unique fun getSpec(key: K) {
        postconditions<V?> { result ->
            (hasFixedEquality(key) && !containsKey(key)) implies (result == null)
        }
    }
}

@ExternalSpec("kotlin.collections.MutableMap")
internal interface MutableMapModel<K, V> : MapModel<K, V> {
    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-mutable-map/put.html: associate the key, returning its previous value or null.
    @Unique @Borrowed fun put(key: K, value: V): V?
    @SpecOf("put") @Unique @Borrowed fun putSpec(key: K, value: V) {
        postconditions<V?> { result ->
            hasFixedEquality(key) implies (result === old(get(key)))
            hasFixedEquality(key) implies (containsKey(key))
            hasFixedEquality(key) implies (get(key) === value)
            hasFixedEquality(value) implies (containsValue(value))
            hasFixedEquality(key) implies (size.toLong() == old(size).toLong() + if (old(containsKey(key))) 0L else 1L)
            forAll<K> { k ->
                triggers(containsKey(k))
                fixedUnequal(k, key) implies (containsKey(k) == old(containsKey(k)))
            }
            forAll<K> { k ->
                triggers(get(k))
                fixedUnequal(k, key) implies (get(k) === old(get(k)))
            }
        }
    }

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-mutable-map/remove.html: remove the key, returning its previous value or null.
    @Unique @Borrowed fun remove(key: K): V?
    @SpecOf("remove") @Unique @Borrowed fun removeSpec(key: K) {
        postconditions<V?> { result ->
            hasFixedEquality(key) implies (result === old(get(key)))
            hasFixedEquality(key) implies (!containsKey(key))
            hasFixedEquality(key) implies (size == old(size) - if (old(containsKey(key))) 1 else 0)
            forAll<K> { k ->
                triggers(containsKey(k))
                fixedUnequal(k, key) implies (containsKey(k) == old(containsKey(k)))
            }
            forAll<K> { k ->
                triggers(get(k))
                fixedUnequal(k, key) implies (get(k) === old(get(k)))
            }
        }
    }

    // https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/-mutable-map/clear.html: remove every entry.
    @Unique @Borrowed fun clear()
    @SpecOf("clear") @Unique @Borrowed fun clearSpec() {
        postconditions<Unit> { size == 0 }
    }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/set.html: associate the key, as put.
@ExternalFunction("kotlin.collections.set")
internal fun <K, V> (@Unique @Borrowed MutableMapModel<K, V>).setModel(key: K, value: V): Unit = TODO()
@SpecOf("setModel") internal fun <K, V> (@Unique @Borrowed MutableMapModel<K, V>).setSpec(key: K, value: V) {
    postconditions<Unit> {
        hasFixedEquality(key) implies (containsKey(key))
        hasFixedEquality(key) implies (get(key) === value)
        hasFixedEquality(key) implies (size.toLong() == old(size).toLong() + if (old(containsKey(key))) 0L else 1L)
        forAll<K> { k ->
            triggers(containsKey(k))
            fixedUnequal(k, key) implies (containsKey(k) == old(containsKey(k)))
        }
        forAll<K> { k ->
            triggers(get(k))
            fixedUnequal(k, key) implies (get(k) === old(get(k)))
        }
    }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/get-or-put.html: the value of the key, or that of
// defaultValue, which is then associated with the key, when the value is null or absent. A call with
// a lambda on a map read from this, a parameter or a val uses the contracts of get and put instead of this model.
@ExternalFunction("kotlin.collections.getOrPut")
internal fun <K, V> (@Unique @Borrowed MutableMapModel<K, V>).getOrPutModel(key: K, defaultValue: () -> V): V = TODO()

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/get-value.html: the mapped value; throws
// NoSuchElementException when the key is absent and the map has no default.
@ExternalFunction("kotlin.collections.getValue")
internal fun <K, V> (@Unique @Borrowed MapModel<K, V>).getValueModel(key: K): V = TODO()
@SpecOf("getValueModel") internal fun <K, V> (@Unique @Borrowed MapModel<K, V>).getValueSpec(key: K) {
    postconditions<V> { result -> (hasFixedEquality(key) && containsKey(key)) implies (result === get(key)) }
    throwsOnlyIf { !containsKey(key) }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/map-values.html: new map with the same keys in the
// same iteration order and transformed values.
@ExternalFunction("kotlin.collections.mapValues")
internal fun <K, V, R> (@Unique @Borrowed MapModel<out K, V>).mapValuesModel(
    transform: (EntryModel<K, V>) -> R,
): @Unique MapModel<K, R> = TODO()
@SpecOf("mapValuesModel") internal fun <K, V, R> (@Unique @Borrowed MapModel<out K, V>).mapValuesSpec(
    transform: (EntryModel<K, V>) -> R,
) {
    postconditions<@Unique MapModel<K, R>> { result ->
        size == old(size)
        keysSequence().size == old(keysSequence().size)
        forAll<Int> { i -> (i >= 0 && i < keysSequence().size) implies (keysSequence()[i] === old(keysSequence()[i])) }
        result.size <= size && ((size > 0) implies (result.size > 0))
        forAll<Int> { i -> forAll<Int> { j ->
            (i >= 0 && i < j && j < keysSequence().size) implies
                (hasFixedEquality(keysSequence()[i]) && hasFixedEquality(keysSequence()[j]) ||
                    knownUnequal(keysSequence()[i], keysSequence()[j]))
        } } implies (
            result.size == size && forAll<Int> { i ->
                (i >= 0 && i < size && i < keysSequence().size && i < result.keysSequence().size) implies
                    (result.keysSequence()[i] === keysSequence()[i])
            }
        )
    }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/set-of.html: empty read-only set.
@ExternalFunction("kotlin.collections.setOf")
internal fun <T> emptySetModel(): @Unique SetModel<T> = TODO()
@SpecOf("emptySetModel") internal fun <T> emptySetSpec() {
    postconditions<@Unique SetModel<T>> { result -> result.size == 0 }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/set-of.html: singleton read-only set.
@ExternalFunction("kotlin.collections.setOf")
internal fun <T> singletonSetModel(element: T): @Unique SetModel<T> = TODO()
@SpecOf("singletonSetModel") internal fun <T> singletonSetSpec(element: T) {
    postconditions<@Unique SetModel<T>> { result -> result.size == 1; hasFixedEquality(element) implies result.contains(element) }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/empty-set.html: empty read-only set.
@ExternalFunction("kotlin.collections.emptySet")
internal fun <T> emptySetFunctionModel(): @Unique SetModel<T> = TODO()
@SpecOf("emptySetFunctionModel") internal fun <T> emptySetFunctionSpec() {
    postconditions<@Unique SetModel<T>> { result -> result.size == 0 }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/set-of.html: read-only set of the distinct elements.
@ExternalFunction("kotlin.collections.setOf")
internal fun <T> setOfModel(vararg elements: T): @Unique SetModel<T> = TODO()
@SpecOf("setOfModel") internal fun <T> setOfSpec(vararg elements: T) {
    postconditions<@Unique SetModel<T>> { result ->
        result.size <= elements.size
        (elements.size > 0) implies (result.size > 0)
    }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/plus.html: new set of the elements in their iteration
// order, followed by the element unless it is already in the set.
@ExternalFunction("kotlin.collections.plus")
internal fun <T> (@Unique @Borrowed SetModel<T>).plusSetElementModel(element: T): @Unique SetModel<T> = TODO()
@SpecOf("plusSetElementModel") internal fun <T> (@Unique @Borrowed SetModel<T>).plusSetElementSpec(element: T) {
    postconditions<@Unique SetModel<T>> { result ->
        iterationSequence() == old(iterationSequence())
        result.size > 0 && result.size.toLong() <= size.toLong() + 1L
        forAll<Int> { i -> forAll<Int> { j ->
            (i >= 0 && i < j && j < iterationSequence().size) implies
                (hasFixedEquality(iterationSequence()[i]) && hasFixedEquality(iterationSequence()[j]) ||
                    knownUnequal(iterationSequence()[i], iterationSequence()[j]))
        } } implies (
            size <= result.size && result.iterationSequence().take(size) == iterationSequence() &&
                ((hasFixedEquality(element) && contains(element)) implies (result.iterationSequence() == iterationSequence())) &&
                ((hasFixedEquality(element) && !contains(element)) implies
                    (result.size.toLong() == size.toLong() + 1L && result.iterationSequence()[size] === element)) &&
                (forAll<Int> { i -> (i >= 0 && i < iterationSequence().size) implies knownUnequal(iterationSequence()[i], element) } implies
                    (result.size.toLong() == size.toLong() + 1L && result.iterationSequence()[size] === element)) &&
                ((equalsItself(element) && element in iterationSequence()) implies (result.iterationSequence() == iterationSequence()))
        )
        hasFixedEquality(element) implies result.contains(element)
        forAll<T> { e ->
            triggers(result.contains(e))
            fixedUnequal(e, element) implies (result.contains(e) == contains(e))
        }
    }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/minus.html: new set of the elements in their iteration
// order, without the element.
@ExternalFunction("kotlin.collections.minus")
internal fun <T> (@Unique @Borrowed SetModel<T>).minusSetElementModel(element: T): @Unique SetModel<T> = TODO()
@SpecOf("minusSetElementModel") internal fun <T> (@Unique @Borrowed SetModel<T>).minusSetElementSpec(element: T) {
    postconditions<@Unique SetModel<T>> { result ->
        iterationSequence() == old(iterationSequence())
        result.size <= size
        forAll<Int> { i -> forAll<Int> { j ->
            (i >= 0 && i < j && j < iterationSequence().size) implies
                (hasFixedEquality(iterationSequence()[i]) && hasFixedEquality(iterationSequence()[j]) ||
                    knownUnequal(iterationSequence()[i], iterationSequence()[j]))
        } } implies (
            size <= result.size.toLong() + 1L &&
                forAll<Int> { k ->
                    triggers(iterationSequence()[k])
                    (k >= 0 && k < iterationSequence().size && iterationSequence()[k] === element && equalsItself(element) &&
                        forAll<Int> { i -> (i >= 0 && i < k) implies knownUnequal(iterationSequence()[i], element) }) implies
                        (result.iterationSequence() == iterationSequence().take(k) + iterationSequence().drop(k + 1))
                } &&
                (forAll<Int> { i -> (i >= 0 && i < iterationSequence().size) implies
                    (hasFixedEquality(iterationSequence()[i]) || knownUnequal(iterationSequence()[i], element)) } implies (
                    ((hasFixedEquality(element) && !contains(element)) implies (result.iterationSequence() == iterationSequence())) &&
                        ((hasFixedEquality(element) && contains(element)) implies exists<Int> { k ->
                            k >= 0 && k < iterationSequence().size && element == iterationSequence()[k] &&
                                result.iterationSequence() == iterationSequence().take(k) + iterationSequence().drop(k + 1)
                        })
                ))
        )
        forAll<Int> { i -> (i >= 0 && i < iterationSequence().size) implies
            (hasFixedEquality(iterationSequence()[i]) || knownUnequal(iterationSequence()[i], element)) } implies
            (hasFixedEquality(element) implies !result.contains(element))
        forAll<T> { e ->
            triggers(result.contains(e))
            fixedUnequal(e, element) implies (result.contains(e) == contains(e))
        }
    }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/mutable-set-of.html: new empty mutable set.
@ExternalFunction("kotlin.collections.mutableSetOf")
internal fun <T> emptyMutableSetModel(): @Unique MutableSetModel<T> = TODO()
@SpecOf("emptyMutableSetModel") internal fun <T> emptyMutableSetSpec() {
    postconditions<@Unique MutableSetModel<T>> { result -> result.size == 0 }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/map-of.html: empty read-only map.
@ExternalFunction("kotlin.collections.mapOf")
internal fun <K, V> emptyMapModel(): @Unique MapModel<K, V> = TODO()
@SpecOf("emptyMapModel") internal fun <K, V> emptyMapSpec() {
    postconditions<@Unique MapModel<K, V>> { result -> result.size == 0 }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/empty-map.html: empty read-only map.
@ExternalFunction("kotlin.collections.emptyMap")
internal fun <K, V> emptyMapFunctionModel(): @Unique MapModel<K, V> = TODO()
@SpecOf("emptyMapFunctionModel") internal fun <K, V> emptyMapFunctionSpec() {
    postconditions<@Unique MapModel<K, V>> { result -> result.size == 0 }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/map-of.html: read-only map of the single pair.
@ExternalFunction("kotlin.collections.mapOf")
internal fun <K, V> singletonMapModel(pair: Pair<K, V>): @Unique MapModel<K, V> = TODO()
@SpecOf("singletonMapModel") internal fun <K, V> singletonMapSpec(pair: Pair<K, V>) {
    postconditions<@Unique MapModel<K, V>> { result -> result.size == 1 }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/map-of.html: read-only map of the pairs; pairs with
// equal keys share one entry.
@ExternalFunction("kotlin.collections.mapOf")
internal fun <K, V> mapOfModel(vararg pairs: Pair<K, V>): @Unique MapModel<K, V> = TODO()
@SpecOf("mapOfModel") internal fun <K, V> mapOfSpec(vararg pairs: Pair<K, V>) {
    postconditions<@Unique MapModel<K, V>> { result ->
        result.size <= pairs.size
        (pairs.size > 0) implies (result.size > 0)
    }
}

// https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.collections/mutable-map-of.html: new empty mutable map.
@ExternalFunction("kotlin.collections.mutableMapOf")
internal fun <K, V> emptyMutableMapModel(): @Unique MutableMapModel<K, V> = TODO()
@SpecOf("emptyMutableMapModel") internal fun <K, V> emptyMutableMapSpec() {
    postconditions<@Unique MutableMapModel<K, V>> { result -> result.size == 0 }
}
