import org.jetbrains.kotlin.formver.plugin.*

@ExternalFunction("kotlin.takeHighestOneBit")
@Pure fun Int.highestOneBitModel(): Int = 0

@SpecOf("highestOneBitModel")
fun Int.highestOneBitSpec() {
    postconditions<Int> { result ->
        (this@highestOneBitSpec > 0) implies (0 < result && result <= this@highestOneBitSpec)
        (this@highestOneBitSpec > 0) implies (this@highestOneBitSpec - result < result)
    }
}
