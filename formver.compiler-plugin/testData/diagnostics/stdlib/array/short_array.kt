// OVERFLOW_CHECKS_ALL
// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>shortRange<!>(a: @Unique @Borrowed ShortArray, i: Int): Int {
    preconditions { 0 <= i && i < a.size }
    postconditions<Int> { r -> -32768 <= r && r <= 32767 && r == a[i].toInt() }
    return a[i].toInt()
}

fun <!VIPER_TEXT!>shortStore<!>(a: @Unique @Borrowed ShortArray, i: Int, v: Short) {
    preconditions { 0 <= i && i < a.size }
    postconditions<Unit> { a[i] == v }
    a[i] = v
}

fun <!VIPER_TEXT!>shortDefault<!>(n: Int) {
    preconditions { n > 0 }
    val a: @Unique ShortArray = ShortArray(n)
    verify(a[n - 1].toInt() == 0)
}

fun <!VIPER_TEXT!>shortInit<!>() {
    val a: @Unique ShortArray = ShortArray(2) { (it - 1).toShort() }
    verify(a[0].toInt() == -1, a[1].toInt() == 0)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a[0].toInt() == 0<!>)
}

fun <!VIPER_TEXT!>shortBounds<!>(a: @Unique @Borrowed ShortArray): Short = <!POSSIBLE_INDEX_OUT_OF_BOUND!>a[a.size]<!>

fun <!VIPER_TEXT!>shortSharedWrite<!>(a: ShortArray) {
    preconditions { a.size > 0 }
    a[0] = 1
    val value = a[0].toInt()
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>value == 1<!>)
}

fun <!VIPER_TEXT!>shortWrongRange<!>(a: @Unique @Borrowed ShortArray) {
    preconditions { a.size > 0 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a[0].toInt() >= 0<!>)
}

fun <!VIPER_TEXT!>shortWrongDefault<!>() {
    val a: @Unique ShortArray = ShortArray(1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a[0].toInt() == 1<!>)
}

fun <!VIPER_TEXT!>shortOverflow<!>(a: @Unique @Borrowed ShortArray) {
    preconditions { a.size > 0 }
    <!INTEGER_OVERFLOW!>a[0]++<!>
}

fun <!VIPER_TEXT!>shortWrongStore<!>(a: @Unique @Borrowed ShortArray) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { a.size > 0 }
    postconditions<Unit> { a[0].toInt() == 0 }
    a[0] = 1
}<!>
