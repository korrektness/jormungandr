// DIAGNOSTIC_KINDS
// LANGUAGE: +MultiPlatformProjects

// MODULE: common
// FILE: common.kt
import org.jetbrains.kotlin.formver.plugin.*

var <!VIPER_TEXT!>initialized<!>: Int = run { 1 }

@Pure fun <!VIPER_TEXT!>commonIdentity<!>(x: Int): Int = x

// MODULE: jvm()()(common)
// FILE: jvm.kt
import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>apply<!>(f: @Pure (Int) -> Int, x: Int): Int = f(x)

fun <!VERIFICATION_SKIPPED!>commonHelper<!>() {
    apply({ <!UNSUPPORTED_FEATURE!>commonIdentity(it)<!> }, 3)
}
