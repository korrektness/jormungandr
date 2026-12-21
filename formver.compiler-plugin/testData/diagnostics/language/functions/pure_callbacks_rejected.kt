// DIAGNOSTIC_KINDS
// FULL_JDK
// WITH_STDLIB
// OVERFLOW_CHECKS_ALL
// EXTERNAL_TEST_LIBRARY: formver.compiler-plugin/testData/support/libraries/callbackLibrary.kt
// EXTERNAL_SPEC: formver.compiler-plugin/testData/support/specifications/callbackSpecs.kt

import external.callbacks.repeated
import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>applyChecked<!>(f: @Pure (Int) -> Int, x: Int): Int {
    postconditions<Int> { result -> result == f(x) }
    return f(x)
}

fun <!VIPER_TEXT!>checkedIdentity<!>() {
    val result = applyChecked({ it }, 3)
    verify(result == 3)
}

fun <!VERIFICATION_SKIPPED!>overflowInGlobalCheckedMode<!>() {
    applyChecked(<!UNSUPPORTED_FEATURE!>{ it + 1 }<!>, Int.MAX_VALUE)
}

fun <!VERIFICATION_SKIPPED!>externalModelCannotRequirePurity<!>() {
    var calls = 0
    val result = <!UNSUPPORTED_FEATURE!>repeated { ++calls }<!>
    verify(result == 0)
}
