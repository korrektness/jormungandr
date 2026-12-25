package org.jetbrains.kotlin.formver.external.bits

import org.jetbrains.kotlin.formver.plugin.*

@ExternalFunction("kotlin.countTrailingZeroBits")
@Pure internal fun Long.trailingZerosModel(): Int = 0
@SpecOf("trailingZerosModel") internal fun Long.trailingZerosSpec() {
    postconditions<Int> { result ->
        result >= 0 && result <= 64
        (result == 64) == (this@trailingZerosSpec == 0L)
    }
}
