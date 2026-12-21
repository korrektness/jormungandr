// FULL_JDK
// WITH_STDLIB
// TRUST_REPORT

import org.jetbrains.kotlin.formver.plugin.*

@TrustedComparable
fun <T : Comparable<T>> <!VIPER_TEXT!>maxOf<!>(a: T, b: T): T {
    postconditions<T> { r -> r >= a && r >= b }
    return if (a > b) a else b
}

@TrustedComparable
fun <T : Comparable<T>> <!VIPER_TEXT!>maxOfThree<!>(a: T, b: T, c: T): T {
    postconditions<T> { r -> r >= a && r >= b && r >= c }
    return maxOf(maxOf(a, b), c)
}

@TrustedComparable
fun <T : Comparable<T>> <!VIPER_TEXT!>stableComparison<!>(a: T, b: T): Int {
    postconditions<Int> { result -> result == a.compareTo(b) }
    return a.compareTo(b)
}

@TrustedComparable
fun <T : Comparable<T>> <!VIPER_TEXT!>notSymmetricInMagnitude<!>(a: T, b: T) {
    if (a.compareTo(b) == 1) verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b.compareTo(a) == -1<!>)
}

@TrustedComparable
fun <T : Comparable<T>> <!VIPER_TEXT!>notAUniqueMaximum<!>(a: T, b: T) {
    if (a >= b) verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a > b<!>)
}

@TrustedComparable
fun <T : Comparable<T>> <!VIPER_TEXT!>receiverChangesDuringArgument<!>(a: T, b: T, flag: Boolean): Int {
    preconditions { flag && a < b }
    postconditions<Int> { result -> result == 0 }
    var receiver = a
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return receiver.compareTo(if (flag) { receiver = b; b } else b)<!>
}

open <!VIPER_TEXT!>class OrderContract<!> {
    @TrustedComparable
    open fun <T : Comparable<T>> <!VIPER_TEXT!>upper<!>(a: T, b: T): T {
        preconditions { a > b }
        postconditions<T> { result -> result >= a }
        return a
    }
}

<!VIPER_TEXT!>class GoodOverride<!> : OrderContract() {
    override fun <T : Comparable<T>> <!VIPER_TEXT!>upper<!>(a: T, b: T): T = a
}

<!VIPER_TEXT!>class BadOverride<!> : OrderContract() {
    override fun <T : Comparable<T>> <!VIPER_TEXT!>upper<!>(a: T, b: T): T = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b<!>
}

fun <T : Comparable<T>> <!VERIFICATION_SKIPPED!>noTrust<!>(a: T) {
    verify(<!OPAQUE_CALL, PURITY_VIOLATION!>a >= a<!>)
}

<!VIPER_TEXT!>class Unlawful<!> : Comparable<Unlawful> {
    override fun <!VIPER_TEXT!>compareTo<!>(other: Unlawful): Int = -1
}

@TrustedComparable
fun <!VERIFICATION_SKIPPED!>concreteOverride<!>(a: Unlawful) {
    verify(<!PURITY_VIOLATION!>a >= a<!>)
}

@TrustedComparable
fun <T : Comparable<T>> <!VERIFICATION_SKIPPED!>unrelatedReceiver<!>(a: Comparable<T>, b: T) {
    verify(<!PURITY_VIOLATION!><!OPAQUE_CALL!>a.compareTo(b)<!> == <!OPAQUE_CALL!>a.compareTo(b)<!><!>)
}
