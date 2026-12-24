package org.jetbrains.kotlin.formver.external.bits

import org.jetbrains.kotlin.formver.plugin.*

@ExternalFunction("kotlin.countLeadingZeroBits")
@Pure internal fun Long.leadingZerosModel(): Int = 0
@SpecOf("leadingZerosModel") internal fun Long.leadingZerosSpec() {
    postconditions<Int> { result ->
        result >= 0 && result <= 64
        (result == 64) == (this@leadingZerosSpec == 0L)
        (result == 0) == (this@leadingZerosSpec < 0L)
    }
}

@ExternalFunction("kotlin.countTrailingZeroBits")
@Pure internal fun Long.trailingZerosModel(): Int = 0
@SpecOf("trailingZerosModel") internal fun Long.trailingZerosSpec() {
    postconditions<Int> { result ->
        result >= 0 && result <= 64
        (result == 64) == (this@trailingZerosSpec == 0L)
    }
}

@ExternalFunction("kotlin.countOneBits")
@Pure internal fun Int.oneBitsModel(): Int = 0
@SpecOf("oneBitsModel") internal fun Int.oneBitsSpec() {
    postconditions<Int> { result ->
        result >= 0 && result <= 32
        (result == 0) == (this@oneBitsSpec == 0)
    }
}
