// DIAGNOSTIC_KINDS
// FILE: caller.kt
import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>boundedCaller<!>(x: Int): Int {
    preconditions { 0 <= x && x <= 100 }
    return sensitiveInline(x) - 1
}

// FILE: sensitive.kt
@file:OverflowSensitive

import org.jetbrains.kotlin.formver.plugin.*

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>sensitiveInline<!>(x: Int): Int = <!INTEGER_OVERFLOW!>x * 2<!>

fun <!VIPER_TEXT!>inSensitiveFile<!>(x: Int): Int = <!INTEGER_OVERFLOW!>x + 1<!>

<!VIPER_TEXT!>class FileMember<!>(val base: Int) {
    fun <!VIPER_TEXT!>member<!>(x: Int): Int = <!INTEGER_OVERFLOW!>base - x<!>
}
