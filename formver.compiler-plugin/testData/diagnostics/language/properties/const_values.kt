// DIAGNOSTIC_KINDS
// WITH_STDLIB
// EXTERNAL_TEST_LIBRARY: formver.compiler-plugin/testData/support/libraries/externalConstants.kt

import external.constants.*
import org.jetbrains.kotlin.formver.plugin.*

const val BITS = 32
const val LOW_BITS = BITS - 1
const val INT_WRAP = Int.MAX_VALUE + 1
const val LONG_WRAP = Long.MIN_VALUE - 1L
const val SHORT_SUM: Short <!INITIALIZER_TYPE_MISMATCH!>=<!> 1 + 2
const val CHAR_SUM = 'a' + 2
const val UINT_WRAP = 0u - 1u
const val ULONG_WRAP = 0uL - 1uL
const val UBYTE: UByte = 200u
const val USHORT: UShort = 65535u
const val TEMPLATE = "x${LOW_BITS}y" + 'z'
const val DOUBLE_SUM = 0.1 + 0.2
const val NOT_A_NUMBER = 0.0 / 0.0
const val FROM_LIBRARY = UINT_CONST + 2u

@Pure
fun <!VIPER_TEXT!>clearLowBits<!>(n: Int): Int {
    preconditions { n >= 1 }
    postconditions<Int> { it % 32 == 0; it <= n - 1; it > n - 33 }
    return (n - 1) and LOW_BITS.inv()
}

fun <!VIPER_TEXT!>integers<!>() {
    verify(
        INT_WRAP == Int.MIN_VALUE,
        LONG_WRAP == Long.MAX_VALUE,
        SHORT_SUM == 3.toShort(),
        CHAR_SUM == 'c',
    )
}

fun <!VIPER_TEXT!>unsigned<!>() {
    verify(
        UINT_WRAP == 4294967295u,
        ULONG_WRAP == 18446744073709551615uL,
        UBYTE.toInt() == 200,
        USHORT.toInt() == 65535,
        FROM_LIBRARY == 1u,
    )
}

fun <!VIPER_TEXT!>template<!>() {
    verify(TEMPLATE == "x31yz")
}

fun <!VIPER_TEXT!>doubleSum<!>() {
    verify(DOUBLE_SUM == 0.30000000000000004)
}

fun <!VIPER_TEXT!>wrongInteger<!>() {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>INT_WRAP > 0<!>)
}

fun <!VIPER_TEXT!>wrongUnsigned<!>() {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>UINT_WRAP == 0u<!>)
}

fun <!VIPER_TEXT!>wrongDouble<!>() {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>DOUBLE_SUM == 0.3<!>)
}

fun <!VIPER_TEXT!>wrongNotANumber<!>() {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>NOT_A_NUMBER == NOT_A_NUMBER<!>)
}

<!VIPER_TEXT!>object Config<!> {
    const val WORD = BITS * 2
    val width = WORD
}

fun <!VIPER_TEXT!>objectValue<!>() {
    verify(Config.width == 64)
}

fun <!VIPER_TEXT!>wrongObjectValue<!>() {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>Config.width == 32<!>)
}
