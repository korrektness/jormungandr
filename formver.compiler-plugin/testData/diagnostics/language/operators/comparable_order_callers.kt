// DIAGNOSTIC_KINDS
// FULL_JDK
// WITH_STDLIB
// TRUST_REPORT

import org.jetbrains.kotlin.formver.plugin.*

@TrustedComparable
fun <T : Comparable<T>> <!VIPER_TEXT!>clamp<!>(value: T, low: T, high: T): T {
    preconditions { low <= high }
    postconditions<T> { result ->
        low <= result && result <= high
        !(low <= value && value <= high) || result === value
    }
    return if (value < low) low else if (value > high) high else value
}

@TrustedComparable
fun <T : Comparable<T>> <!VIPER_TEXT!>clampBelowOnly<!>(value: T, low: T, high: T): T {
    preconditions { low <= high }
    postconditions<T> { result -> low <= result && result <= high }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return if (value < low) low else value<!>
}

@TrustedComparable
fun <T : Comparable<T>> <!VIPER_TEXT!>larger<!>(a: T, b: T): T {
    postconditions<T> { result ->
        result >= a && result >= b
        result === a || result === b
    }
    return if (a >= b) a else b
}

@TrustedComparable
fun <T : Comparable<T>> <!VIPER_TEXT!>smallerWithLargerContract<!>(a: T, b: T): T {
    postconditions<T> { result -> result >= a && result >= b }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED, VERIFICATION_CONDITION_NOT_ESTABLISHED!>return if (a <= b) a else b<!>
}

@TrustedComparable
fun <T : Comparable<T>> <!VIPER_TEXT!>largerOrFirst<!>(a: T, b: T?): T {
    postconditions<T> { result ->
        result >= a
        b == null || result >= b
    }
    return if (b != null && b > a) b else a
}

@TrustedComparable
fun <T : Comparable<T>?> <!VERIFICATION_SKIPPED!>nullableBound<!>(a: T, b: T): Boolean {
    postconditions<Boolean> { result -> a == null || result == (<!OPAQUE_CALL, UNSUPPORTED_FEATURE!>a >= b<!>) }
    return a == null || <!OPAQUE_CALL!>a >= b<!>
}

fun <T : Comparable<T>> <!VERIFICATION_SKIPPED!>untrustedContract<!>(a: T, b: T): T {
    postconditions<T> { result -> <!OPAQUE_CALL, UNSUPPORTED_FEATURE!>result >= a<!> }
    return if (<!OPAQUE_CALL!>a >= b<!>) a else b
}

@TrustedComparable
fun <T : Comparable<T>> <!VIPER_TEXT!>tie<!>(a: T, b: T) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { a <= b && b <= a }
    postconditions<Unit> { a === b }
}<!>

fun <!VIPER_TEXT!>intCaller<!>(x: Int) {
    val clamped = clamp(x, 1, 3)
    verify(1 <= clamped && clamped <= 3)
    val result = larger(x, 7)
    verify(result >= x && result >= 7)
}

fun <!VIPER_TEXT!>intCallerBrokenPrecondition<!>() {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>clamp(2, 3, 1)<!>
}

fun <!VIPER_TEXT!>intCallerWrongResult<!>(x: Int) {
    val result = larger(x, 7)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>result == 7<!>)
}

fun <!VIPER_TEXT!>longCaller<!>(x: Long) {
    val result = larger(x, 7L)
    verify(result >= x && result >= 7L)
}

fun <!VIPER_TEXT!>charCaller<!>(x: Char) {
    val result = larger(x, 'a')
    verify(result >= x && result >= 'a')
}

<!VIPER_TEXT!>class Unlawful<!>(val rank: Int) : Comparable<Unlawful> {
    override fun <!VIPER_TEXT!>compareTo<!>(other: Unlawful): Int = -1
}

fun <!VIPER_TEXT!>unlawfulCaller<!>(a: Unlawful, b: Unlawful): Unlawful {
    postconditions<Unlawful> { result -> result === a || result === b }
    return larger(a, b)
}

fun <!VIPER_TEXT!>unlawfulCallerRank<!>(a: Unlawful, b: Unlawful) {
    val result = larger(a, b)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>result.rank >= a.rank<!>)
}

@Pure
@TrustedComparable
fun <T : Comparable<T>> <!VIPER_TEXT!>atLeast<!>(a: T, b: T): Boolean = a >= b

fun <!VIPER_TEXT!>unlawfulReflexive<!>(a: Unlawful) {
    verify(atLeast(a, a))
}
