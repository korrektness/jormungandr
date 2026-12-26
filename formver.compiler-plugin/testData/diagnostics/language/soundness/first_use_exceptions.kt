// DIAGNOSTIC_KINDS
// TRUST_REPORT
// VACUOUS: Throwing con_Throwing EXIT
// FILE: parsing.kt
val <!VIPER_TEXT!>parsed<!>: Int = <!OPAQUE_CALL!>"x".toInt()<!>

// FILE: uses.kt
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>object Quiet<!> { val limit = 3 }

<!VIPER_TEXT!>enum class Sizes<!>(val bits: Int) { SMALL(8), LARGE(64) }

<!VIPER_TEXT!>object Throwing<!> { init { throw IllegalStateException() } }

<!VIPER_TEXT!>class Positive<!>(val n: Int) { init { require(n > 0) } }

<!VIPER_TEXT!>object Requiring<!> { val positive = Positive(0) }

fun <!VIPER_TEXT!>usesThrowing<!>(): Int {
    throwsOnlyIf { false }
    val throwing = Throwing
    val requiring = Requiring
    return Quiet.limit + Sizes.SMALL.bits
}
