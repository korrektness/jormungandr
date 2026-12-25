// DIAGNOSTIC_KINDS
// WITH_STDLIB

import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Counter<!>(var n: Int)

fun <!VIPER_TEXT!>sizeOnEntry<!>(xs: MutableList<Int>) {
    preconditions { xs.size == 0 }
    verify(xs.size == 0)
}

fun <!VIPER_TEXT!>functionValueMayAdd<!>(g: (MutableList<Int>) -> Unit, xs: MutableList<Int>) {
    preconditions { xs.size == 0 }
    g(xs)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>xs.size == 0<!>)
}

fun <!VIPER_TEXT!>ownedForgotten<!>(g: () -> Unit, xs: @Unique MutableList<Int>) {
    preconditions { xs.size == 0 }
    g()
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>xs.size == 0<!>)
}

fun <!VIPER_TEXT!>exceptionAfterAdd<!>(g: (MutableList<Int>) -> Unit, xs: MutableList<Int>) {
    preconditions { xs.size == 0 }
    try { g(xs) } catch (e: Exception) { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>xs.size == 0<!>) }
}

<!INTEGER_OVERFLOW!>fun <!VIPER_TEXT!>addThroughAlias<!>(xs: MutableList<Int>, ys: MutableList<Int>) {
    preconditions { ys.size == 0 }
    xs.add(1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>ys.size == 0<!>)
}<!>

fun <!VIPER_TEXT!>getterMayChange<!>(xs: Collection<Int>) {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>xs.size == xs.size<!>)
}

fun <!VIPER_TEXT!>sizeIsNeverNegative<!>(xs: Collection<Int>) {
    verify(xs.size >= 0)
}

<!INTEGER_OVERFLOW!>fun <!VIPER_TEXT!>addIsKnown<!>(xs: MutableList<Int>) {
    postconditions<Unit> { xs.size == <!INTEGER_OVERFLOW!>old(xs.size) + 1<!> }
    xs.add(1)
}<!>

<!INTEGER_OVERFLOW!>fun <!VIPER_TEXT!>localAdd<!>(c: Counter) {
    preconditions { c.n == 5 }
    val xs = <!OPAQUE_CALL!>mutableListOf<Int>()<!>
    val before = xs.size
    xs.add(1)
    verify(c.n == 5)
    verify(xs.size == before + 1)
    refute(xs.size == before)
}<!>
