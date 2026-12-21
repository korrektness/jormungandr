// DIAGNOSTIC_KINDS
// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

fun <!VERIFICATION_SKIPPED!>longThenFinally<!>(x: Int): Int {
    val s = <!DEPRECATED_IDENTITY_EQUALS, UNSUPPORTED_FEATURE!>x === x<!>
    try {
        verify(x == x)
    } finally {
        verify(true)
    }
    return x
}
