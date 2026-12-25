import org.jetbrains.kotlin.formver.plugin.*

@ExternalFunction("kotlin.collections.indexOf")
fun IntArray.indexOfModel(element: Int): Int {
    preconditions { element > 0 }
    postconditions<Int> { result -> result < 100 }
    return 0
}

@ExternalFunction("kotlin.collections.contains")
fun <T> @Unique Array<out T>.containsModel(element: T): Boolean {
    preconditions { size > 0 }
    return false
}

@ExternalFunction("kotlin.hashCode")
fun Any?.hashCodeModel(): Int {
    preconditions { this@hashCodeModel != null }
    postconditions<Int> { result -> result >= 0 }
    return 0
}
