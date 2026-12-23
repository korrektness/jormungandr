package external.models

import org.jetbrains.kotlin.formver.plugin.*

@ExternalSpec("kotlin.collections.Map")
interface MapModel<K, out V> {
    @Pure @Unique fun containsKey(key: K): Boolean
}

@ExternalSpec("kotlin.collections.MutableMap")
interface MutableMapModel<K, V> : MapModel<K, V> {
    @Unique @Borrowed fun put(key: K, value: V): V?
}

@ExternalFunction("kotlin.collections.getOrPut")
fun <K, V> (@Unique @Borrowed MutableMapModel<K, V>).getOrPutModel(key: K, defaultValue: () -> V): V {
    postconditions<V> { containsKey(key) }
    TODO()
}
