// FULL_JDK
// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>slice<!>(s: String, start: Int, end: Int): Int {
    preconditions { 0 <= start && start <= end && end <= s.length }
    postconditions<Int> { it == end - start }
    throwsOnlyIf { false }
    val b: @Unique StringBuilder = StringBuilder()
    return b.append(s, start, end).length
}

fun <!VIPER_TEXT!>sliceOrder<!>() {
    var s = "abc"
    var start = 1
    val b: @Unique StringBuilder = StringBuilder()
    b.append('!').append(s, start, run { s = "def"; start = 0; 2 }).append('?')
    verify(b.toString() == "!b?")
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b.toString() == "!bc?"<!>)
}

fun <!VIPER_TEXT!>invalidSlice<!>(b: StringBuilder, s: String, start: Int, end: Int) {
    throwsOnlyIf { false }
    <!THROWS_CONDITION_NOT_ESTABLISHED!>b.append(s, start, end)<!>
}

fun <!VIPER_TEXT!>reversedSlice<!>(b: StringBuilder) {
    var caught = false
    try {
        b.append("xyz", 2, 1)
    } catch (e: IndexOutOfBoundsException) {
        caught = true
    }
    verify(caught)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!caught<!>)
}
