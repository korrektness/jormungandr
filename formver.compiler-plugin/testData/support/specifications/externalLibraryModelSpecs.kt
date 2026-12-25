import org.jetbrains.kotlin.formver.plugin.*

@ExternalFunction("kotlin.collections.copyOf")
fun @Borrowed IntArray.copyOfModel(): IntArray {
    preconditions { size > 0 }
    postconditions<IntArray> { result -> result.size < 100 }
    return IntArray(0)
}

@ExternalFunction("kotlin.collections.copyOf")
fun IntArray.copyOfSizeModel(newSize: Int): IntArray = this

@ExternalFunction("kotlin.collections.fill")
fun @Unique @Borrowed IntArray.fillModel(element: Int, fromIndex: Int, toIndex: Int) {
    preconditions { element > 0 }
}

@ExternalFunction("kotlin.ranges.coerceAtLeast")
fun Int.coerceAtLeastModel(minimumValue: Int): Int {
    preconditions { minimumValue > 0 }
    postconditions<Int> { result -> result < 100 }
    return 0
}

@ExternalFunction("kotlin.ranges.until")
fun Int.untilModel(to: Int): IntRange {
    preconditions { to > 0 }
    return this..to
}

@ExternalFunction("kotlin.collections.any")
inline fun IntArray.anyModel(predicate: (Int) -> Boolean): Boolean {
    preconditions { size > 0 }
    postconditions<Boolean> { result -> result }
    return true
}

@ExternalFunction("kotlin.collections.all")
inline fun <T> @Unique @Borrowed Iterable<T>.allModel(predicate: (T) -> Boolean): Boolean {
    postconditions<Boolean> { result -> result }
    return true
}

@ExternalFunction("kotlin.isNaN")
fun Double.isNaNModel(): Boolean {
    postconditions<Boolean> { result -> !result }
    return false
}

@ExternalSpec("kotlin.Double")
interface DoubleModel {
    operator fun plus(other: Double): Double {
        preconditions { other == 1.0 }
        return other
    }
    operator fun compareTo(other: Double): Int {
        postconditions<Int> { result -> result > 0 }
        return 1
    }
}

@ExternalFunction("kotlin.text.clear")
fun @Unique @Borrowed StringBuilder.clearModel(): StringBuilder {
    preconditions { length > 0 }
    return StringBuilder()
}

@ExternalFunction("kotlin.arrayOfNulls")
inline fun <reified T> arrayOfNullsModel(size: Int): Array<T?> {
    preconditions { size > 5 }
    return emptyArray()
}

@ExternalFunction("kotlin.require")
fun requireModel(value: Boolean) {
    preconditions { value }
}

@ExternalFunction("kotlin.to")
infix fun <A, B> A.toModel(that: B): Pair<A, B> = Pair(this, that)

@ExternalProperty("kotlin.collections.lastIndex")
@Pure val <T> Array<out T>.lastIndexModel: Int
    get() = 0

@SpecOf("lastIndexModel")
fun <T> Array<out T>.lastIndexSpec() {
    postconditions<Int> { result -> result < 100 }
}

@ExternalFunction("kotlin.let")
fun <T, R> T.letModel(block: (T) -> R): R {
    preconditions { this@letModel != null }
    return block(this)
}
