// DIAGNOSTIC_KINDS
// EXTERNAL_SPEC: formver.compiler-plugin/testData/support/specifications/externalSearchSpecs.kt
import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>search<!>(a: IntArray): Int {
    postconditions<Int> { it < 100 }
    return a.indexOf(1)
}

fun <!VIPER_TEXT!>searchViolates<!>(a: IntArray): Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.indexOf(0)<!>

fun <!VIPER_TEXT!>consumes<!>(a: @Unique Array<String>): Boolean {
    preconditions { a.size > 0 }
    return a.contains("x")
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrows<!>(a: @Unique @Borrowed Array<String>): Boolean {
    preconditions { a.size > 0 }
    <!EXIT_UNIQUENESS_INCONSISTENCY!>return <!UNCHECKED_LIBRARY_CALL!><!LOCALITY_MISMATCH!>a<!>.contains("x")<!><!>
}

fun <@LawfulEquality E> <!VIPER_TEXT!>hash<!>(e: E?): Int {
    preconditions { e != null }
    postconditions<Int> { it >= 0 }
    return e.hashCode()
}

fun <@LawfulEquality E> <!VIPER_TEXT!>hashViolates<!>(e: E?): Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>e.hashCode()<!>
