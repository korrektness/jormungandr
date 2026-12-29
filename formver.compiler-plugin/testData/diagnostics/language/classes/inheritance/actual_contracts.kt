// DIAGNOSTIC_KINDS
// LANGUAGE: +MultiPlatformProjects

// MODULE: common
// FILE: common.kt

import org.jetbrains.kotlin.formver.plugin.*

expect fun <!VIPER_TEXT!>requiresPositive<!>(n: Int)
expect fun <!VIPER_TEXT!>requiresNothing<!>(n: Int): Int
fun <!VIPER_TEXT!>callsRequiresPositive<!>() { requiresPositive(-1) }

expect <!VIPER_TEXT!>class InheritsRequirement<!>() { fun <!VIPER_TEXT!>need<!>(n: Int) }
expect <!VIPER_TEXT!>class AliasedRequirement<!>() { fun <!VIPER_TEXT!>need<!>(n: Int) }
expect <!VIPER_TEXT!>class DeclaresMembers<!>() {
    fun <!VIPER_TEXT!>need<!>(n: Int)
    fun <!VIPER_TEXT!>free<!>(n: Int)
}

// MODULE: jvm()()(common)
// FILE: jvm.kt

import org.jetbrains.kotlin.formver.plugin.*

actual fun <!OVERRIDE_NOT_REFINING, VIPER_TEXT!>requiresPositive<!>(n: Int) {
    preconditions { n > 0 }
}
actual fun <!VIPER_TEXT!>requiresNothing<!>(n: Int): Int {
    postconditions<Int> { it == n }
    return n
}

open <!VIPER_TEXT!>class RequiresPositive<!> {
    fun <!VIPER_TEXT!>need<!>(n: Int) {
        preconditions { n > 0 }
    }
}
<!UNSUPPORTED_FEATURE!>actual <!VIPER_TEXT!>class InheritsRequirement<!> : RequiresPositive()<!>
<!UNSUPPORTED_FEATURE!>actual typealias AliasedRequirement = RequiresPositive<!>
actual <!VIPER_TEXT!>class DeclaresMembers<!> {
    actual fun <!OVERRIDE_NOT_REFINING, VIPER_TEXT!>need<!>(n: Int) {
        preconditions { n > 0 }
    }
    actual fun <!VIPER_TEXT!>free<!>(n: Int) {}
}
