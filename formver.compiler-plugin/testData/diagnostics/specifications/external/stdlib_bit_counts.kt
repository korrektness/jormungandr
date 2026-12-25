// FULL_JDK
// WITH_STDLIB
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/BitCount.kt

import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>trailingZerosRange<!>(x: Long) {
    val n = x.countTrailingZeroBits()
    verify(0 <= n && n <= 64)
    verify((x == 0L) implies (n == 64))
    if (x != 0L) verify(n <= 63)
}

fun <!VIPER_TEXT!>trailingZerosNotExact<!>(x: Long) {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x.countTrailingZeroBits() == 1<!>)
}
