// DIAGNOSTIC_KINDS
// WITH_STDLIB
// EXTERNAL_SPEC: formver.compiler-plugin/testData/support/specifications/effectfulDefaultSpecs.kt
// EXTERNAL_TEST_LIBRARY: formver.compiler-plugin/testData/support/libraries/effectfulDefaults.kt

import external.effects.firstOf
import external.effects.firstOfAll
import external.effects.firstOfTwo
import org.jetbrains.kotlin.formver.plugin.*

<!UNSUPPORTED_FEATURE!>class Omitting(a: IntArray) { val first = firstOf(a) }<!>
<!VIPER_TEXT!>class Giving<!>(a: IntArray) { val first = firstOf(a, 2) }

fun <!VIPER_TEXT!>constructsOmitting<!>(a: IntArray) {
    postconditions<Unit> { changes() }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>Omitting(a)<!>
}

fun <!VIPER_TEXT!>constructsGiving<!>(a: IntArray) {
    postconditions<Unit> { changes() }
    Giving(a)
}

fun <!VIPER_TEXT!>omits<!>(a: IntArray): Int {
    postconditions<Int> { changes() }
    return <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>firstOf(a)<!>
}

fun <!VIPER_TEXT!>givesWithoutClause<!>(a: IntArray) {
    preconditions { a.size > 0; a[0] == 4 }
    firstOf(a, 2)
    verify(a[0] == 4)
}

fun <!VIPER_TEXT!>omitsWithoutClause<!>(a: IntArray) {
    preconditions { a.size > 0; a[0] == 4 }
    firstOf(a)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a[0] == 4<!>)
}

fun <!VIPER_TEXT!>omitsOwned<!>(a: @Unique IntArray) {
    preconditions { a.size > 0; a[0] == 4 }
    firstOf(a)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a[0] == 4<!>)
}

fun <!VIPER_TEXT!>givesOwned<!>(a: @Unique IntArray) {
    preconditions { a.size > 0; a[0] == 4 }
    firstOf(a, 2)
    verify(a[0] == 4)
}

fun <!VIPER_TEXT!>omitsOwnedInLoop<!>(a: @Unique IntArray, n: Int) {
    preconditions { a.size > 0; a[0] == 4 }
    var i = 0
    while (i < n) {
        firstOf(a)
        i = i + 1
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a[0] == 4<!>)
}

<!VIPER_TEXT!>class Pair<!>(var left: @Unique IntArray, var right: @Unique IntArray)

fun <!VIPER_TEXT!>omitsOwnedProperty<!>(p: @Unique Pair) {
    preconditions { p.left.size > 0; p.left[0] == 4 }
    firstOf(p.left)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>p.left[0] == 4<!>)
}

fun <!VIPER_TEXT!>omitsKeepsOtherProperty<!>(p: @Unique Pair) {
    preconditions { p.right.size > 0; p.right[0] == 4 }
    firstOf(p.left)
    verify(p.right[0] == 4)
}

fun <!VIPER_TEXT!>omitsConditional<!>(p: @Unique Pair, c: Boolean) {
    preconditions { p.left.size > 0; p.left[0] == 4 }
    firstOf(if (c) p.left else p.right)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>p.left[0] == 4<!>)
}

fun <!VIPER_TEXT!>omitsAfterMove<!>(a: @Unique IntArray, p: @Unique Pair) {
    preconditions { a.size > 0; a[0] == 4 }
    firstOfTwo(a, run { p.left = a; 1 })
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>p.left.size > 0 && p.left[0] == 4<!>)
}

fun <!VIPER_TEXT!>omitsAfterReplacement<!>(p: @Unique Pair, b: @Unique IntArray) {
    preconditions { p.left.size > 0; p.left[0] == 4 }
    firstOfTwo(p.left, run { p.right = p.left; p.left = b; 1 })
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>p.right.size > 0 && p.right[0] == 4<!>)
}

fun <!VIPER_TEXT!>omitsAfterCallback<!>(p: @Unique Pair, f: (@Borrowed Pair) -> Unit) {
    preconditions { p.left.size > 0; p.left[0] == 4 }
    firstOfTwo(p.left, run { f(p); if (p.right.size > 0) p.right[0] = 4; 1 })
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>p.right.size == 0 || p.right[0] == 4<!>)
}

fun <!VIPER_TEXT!>writesFirst<!>(a: @Borrowed IntArray, value: Int = 0) {
    if (a.size > 0) a[0] = value
}

fun <!VIPER_TEXT!>lendsPropertyWithDefault<!>(p: @Unique Pair) {
    preconditions { p.left.size > 0; p.left[0] == 4 }
    writesFirst(p.left)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>p.left[0] == 4<!>)
}

fun <!VIPER_TEXT!>sharesAsVararg<!>(p: @Unique Pair) {
    preconditions { p.right.size > 0; p.right[0] == 4 }
    firstOfAll(p.left)
    verify(p.right[0] == 4)
}
