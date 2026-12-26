// DIAGNOSTIC_KINDS
// WITH_STDLIB

import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Counter<!>(var n: Int)

fun <!VERIFICATION_SKIPPED!>sizeOnEntry<!>(xs: MutableList<Int>) {
    preconditions { <!UNCHECKED_LIBRARY_CALL, UNSUPPORTED_FEATURE!>xs.size<!> == 0 }
    verify(<!UNCHECKED_LIBRARY_CALL!>xs.size<!> == 0)
}

fun <!VIPER_TEXT!>ownedSizeSurvivesCall<!>(g: () -> Unit, xs: @Unique MutableList<Int>) {
    preconditions { xs.size == 0 }
    g()
    verify(xs.size == 0)
}

fun <!VIPER_TEXT!>getterMayChange<!>(xs: Collection<Int>) {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!><!UNCHECKED_LIBRARY_CALL!>xs.size<!> == <!UNCHECKED_LIBRARY_CALL!>xs.size<!><!>)
}

fun <!VIPER_TEXT!>sizeIsNeverNegative<!>(xs: Collection<Int>) {
    verify(<!UNCHECKED_LIBRARY_CALL!>xs.size<!> >= 0)
}

fun <!VIPER_TEXT!>localAdd<!>(c: Counter) {
    preconditions { c.n == 5 }
    val xs = mutableListOf<Int>()
    val before = xs.size
    xs.add(1)
    verify(c.n == 5)
    verify(xs.size == before + 1)
    refute(xs.size == before)
}
