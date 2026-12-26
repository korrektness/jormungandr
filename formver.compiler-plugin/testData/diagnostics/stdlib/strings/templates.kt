// DIAGNOSTIC_KINDS
// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>templateInThrow<!>(x: Int, c: Char): Int {
    postconditions<Int> { it >= 0 }
    if (x < 0) throw IllegalArgumentException("bad $x at $c")
    return x
}

fun <!VIPER_TEXT!>templateOfStringsAndChars<!>(s: String, c: Char) {
    preconditions { s.length <= 2147483645 }
    verify(
        "<$s>" == "<" + s + ">",
        "$c$c" == "" + c + c,
        "${s}x".length == s.length + 1,
        "$s$c"[s.length] == c,
    )
}

fun <!VIPER_TEXT!>templateOfLiterals<!>() {
    verify("a${'b'}${1}" == "ab1")
}

fun <!VIPER_TEXT!>unsignedLiteralTemplate<!>() {
    val s = "${18446744073709551615uL}"
    verify(s == "18446744073709551615")
}

fun <!VIPER_TEXT!>signedTextIsNotUnsignedLiteralTemplate<!>() {
    val s = "${18446744073709551615uL}"
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>s == "-1"<!>)
}

<!VIPER_TEXT!>class Counter<!>(var n: Int)

fun <!VIPER_TEXT!>templateKeepsShared<!>(
    counter: Counter, i: Int?, l: Long, u: UInt, d: Double, f: Float, b: Boolean, s: String?, c: Char?,
) {
    preconditions { counter.n == 7 }
    val nothing = null
    val message = "index: $i $l $u $d $f $b $s $c $nothing"
    verify(counter.n == 7)
    refute(false)
}

fun <!VIPER_TEXT!>plusKeepsShared<!>(counter: Counter, i: Int) {
    preconditions { counter.n == 7 }
    var message = "index: " + i
    message += i
    verify(counter.n == 7)
}

fun <!VIPER_TEXT!>catchesLongConcatenation<!>(counter: Counter, s: String): Boolean {
    preconditions { counter.n == 7 }
    try {
        val message = s + null
        return true
    } catch (e: OutOfMemoryError) {
        verify(counter.n == 7)
        refute(false)
        return false
    }
}
