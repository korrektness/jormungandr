import org.jetbrains.kotlin.formver.plugin.*

@ExternalSpec("kotlin.collections.IntIterator")
interface IntIteratorModel {
    operator fun next(): Int {
        postconditions<Int> { result -> result > 5 }
        return 6
    }
}

@ExternalSpec("kotlin.Array")
interface ArrayModel<T> {
    operator fun get(index: Int): T {
        preconditions { index > 0 }
        TODO()
    }
    operator fun set(index: Int, value: @Unique @Borrowed T) {
        preconditions { index > 0 }
    }
}
