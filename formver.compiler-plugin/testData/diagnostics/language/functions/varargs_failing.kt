// OVERFLOW_CHECKS_ALL
// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>count<!>(vararg xs: Int): Int {
    postconditions<Int> { it == xs.size }
    return xs.size
}

fun <!VIPER_TEXT!>wrongCount<!>() {
    val n = count(1, 2, 3)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n == 2<!>)
}

fun <!VIPER_TEXT!>sharedSpreadSize<!>(a: IntArray) {
    val n = count(1, *a)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n == 1<!>)
}

fun <!VIPER_TEXT!>wrongFactorySize<!>(x: String) {
    val one = arrayOf(x)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>one.size == 2<!>)
}

fun <!VIPER_TEXT!>platformSpreadMayThrow<!>(ref: java.util.concurrent.atomic.AtomicReference<IntArray>) {
    val xs = <!OPAQUE_CALL!>ref.get()<!>
    var thrown = false
    try {
        intArrayOf(*xs)
    } catch (e: Exception) {
        thrown = true
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>)
}

fun <!VIPER_TEXT!>primitiveSpreadMayThrow<!>(ref: java.util.concurrent.atomic.AtomicReference<IntArray>) {
    val xs = <!OPAQUE_CALL!>ref.get()<!>
    var thrown = false
    try {
        count(1, *xs)
    } catch (e: Exception) {
        thrown = true
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>)
}

fun <!VIPER_TEXT!>nullSpreadReturns<!>(ref: java.util.concurrent.atomic.AtomicReference<Array<String>>) {
    val xs = <!OPAQUE_CALL!>ref.get()<!>
    arrayOf("a", *xs)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>xs != null<!>)
}

fun <!VIPER_TEXT!>overflowingElement<!>(x: Int) {
    count(1, <!INTEGER_OVERFLOW!>x + 1<!>)
}
