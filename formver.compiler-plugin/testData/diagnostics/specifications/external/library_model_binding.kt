// DIAGNOSTIC_KINDS
// EXTERNAL_SPEC: formver.compiler-plugin/testData/support/specifications/externalLibraryModelSpecs.kt
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>copies<!>(a: @Unique @Borrowed IntArray) {
    preconditions { a.size > 0 }
    val copy = a.copyOf()
    verify(copy.size < 100)
}

fun <!VIPER_TEXT!>copiesEmpty<!>(a: IntArray): IntArray = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.copyOf()<!>

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>copyConsumes<!>(a: @Unique @Borrowed IntArray): IntArray = <!EXIT_UNIQUENESS_INCONSISTENCY!><!LOCALITY_MISMATCH!>a<!>.copyOf(1)<!>

fun <!VIPER_TEXT!>fills<!>(a: @Unique @Borrowed IntArray) {
    a.fill(1, 0, 0)
}

fun <!VIPER_TEXT!>fillsZero<!>(a: @Unique @Borrowed IntArray) {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.fill(0, 0, 0)<!>
}

fun <!VIPER_TEXT!>coerces<!>(x: Int): Int {
    postconditions<Int> { it < 100 }
    return x.coerceAtLeast(1)
}

fun <!VIPER_TEXT!>coercesToZero<!>(x: Int): Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x.coerceAtLeast(0)<!>

fun <!VIPER_TEXT!>inRange<!>(x: Int): Boolean = <!OPAQUE_CALL!>x in <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>0 until 0<!><!>

fun <!VIPER_TEXT!>iterates<!>() {
    for (i in <!OPAQUE_CALL, OPAQUE_CALL, UNCHECKED_LIBRARY_CALL, VERIFICATION_CONDITION_NOT_ESTABLISHED!>0 until 0<!>) {}
}

fun <!VIPER_TEXT!>anyElement<!>(a: IntArray): Boolean {
    preconditions { a.size > 0 }
    postconditions<Boolean> { it }
    return a.any { it > 0 }
}

fun <!VIPER_TEXT!>anyOfEmpty<!>(a: IntArray): Boolean = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.any { it > 0 }<!>

fun <!VIPER_TEXT!>allOwned<!>(list: @Unique @Borrowed MutableList<Int>): Boolean {
    postconditions<Boolean> { it }
    return list.all { it > 0 }
}

fun <!VIPER_TEXT!>notANumber<!>(x: Double): Boolean {
    postconditions<Boolean> { !it }
    return x.isNaN()
}

fun <!VIPER_TEXT!>adds<!>(x: Double): Double = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x + 2.0<!>

fun <!VIPER_TEXT!>compares<!>(x: Double, y: Double): Boolean {
    postconditions<Boolean> { it }
    return x > y
}

fun <!VIPER_TEXT!>clears<!>(text: @Unique @Borrowed StringBuilder) {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>text.clear()<!>
}

fun <!VIPER_TEXT!>allocates<!>() {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>arrayOfNulls<String>(1)<!>
}

fun <!VIPER_TEXT!>requires<!>(b: Boolean) {
    throwsOnlyIf { true }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>require(b)<!>
}

fun <!VIPER_TEXT!>last<!>(a: Array<String>): Int {
    postconditions<Int> { it < 100 }
    return a.lastIndex
}

fun <!VIPER_TEXT!>pairs<!>(): Pair<Int, Int> {
    throwsOnlyIf { false }
    return <!THROWS_CONDITION_NOT_ESTABLISHED!>1 to 2<!>
}

<!VIPER_TEXT!>class Limit<!>(val length: Int) {
    fun <!VIPER_TEXT!>allows<!>(text: String): Boolean = text.length <= length
}

fun <!VIPER_TEXT!>passesReference<!>(limit: Limit, text: String): Boolean = text.let(limit::allows)
