package external.callbacks.model

import org.jetbrains.kotlin.formver.plugin.*

@ExternalFunction("external.callbacks.repeated")
fun repeatedModel(f: @Pure (Int) -> Int): Int {
    postconditions<Int> { result -> result == f(0) - f(0) }
    return 0
}
