// DIAGNOSTIC_KINDS
// TRUST_REPORT
import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>adds<!>(x: Double): Double = x + 1.0

fun <!VIPER_TEXT!>orders<!>(x: Double, y: Double): Boolean = x < y

fun <!VIPER_TEXT!>ordersMixed<!>(x: Float, y: Int): Boolean = x < y

fun <!VIPER_TEXT!>negativeLiteral<!>(): Double = -1.0

fun <!VIPER_TEXT!>boxed<!>(x: Double) {
    verify(x.equals(x))
}

fun <!VIPER_TEXT!>clamps<!>(x: Double): Double = x.coerceIn(0.0, 1.0)

fun <!VIPER_TEXT!>clampsInt<!>(x: Int): Int = x.coerceIn(0, 1)

@Pure
fun <!VIPER_TEXT!>half<!>(x: Float): Float = x / 2

fun <!VIPER_TEXT!>usesHalf<!>(x: Float): Float = half(x)

fun <!VIPER_TEXT!>integers<!>(x: Int): Boolean = x < 1
