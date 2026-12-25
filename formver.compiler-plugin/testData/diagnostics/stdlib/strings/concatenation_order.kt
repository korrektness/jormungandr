// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Writes<!>(var n: Int) {
    override fun <!VIPER_TEXT!>toString<!>(): String {
        n = 9
        return "writes"
    }
}

<!VIPER_TEXT!>class Plain<!>(var n: Int)

fun <!VIPER_TEXT!>set5<!>(c: Writes): Int {
    postconditions<Int> { c.n == 5 }
    c.n = 5
    return 1
}

fun <!VIPER_TEXT!>template<!>(c: Writes) {
    val s = "$c${set5(c)}"
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 5<!>)
}

fun <!VIPER_TEXT!>plusChain<!>(c: Writes) {
    val s = "" + c + set5(c)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 5<!>)
}

fun <!VIPER_TEXT!>nested<!>(c: Writes) {
    val s = "${"$c"}${set5(c)}"
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 5<!>)
}

fun <!VIPER_TEXT!>caught<!>(c: Writes) {
    var x = 0
    try {
        val s = "$c${set5(c).also { x = 1 }}"
    } catch (e: Exception) {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x == 0 || c.n == 5<!>)
    }
}

fun <!VIPER_TEXT!>setPlain5<!>(c: Plain): Int {
    postconditions<Int> { c.n == 5 }
    c.n = 5
    return 1
}

fun <!VIPER_TEXT!>runsNoToString<!>(c: Plain) {
    val s = "$c${setPlain5(c)}"
    verify(c.n == 5)
}

fun <!VERIFICATION_SKIPPED!>explicit<!>(c: Writes) {
    val s = "" + <!UNSUPPORTED_FEATURE!>c<!>.toString() + set5(c)
}

fun <!VERIFICATION_SKIPPED!>builder<!>(b: StringBuilder) {
    val s = "${<!UNSUPPORTED_FEATURE!>b<!>.toString()}${b.append("x").length}"
}

fun <!VIPER_TEXT!>explicitBeforeLocal<!>(c: Writes, k: Int) {
    val s = "" + c.toString() + k
}
