// DIAGNOSTIC_KINDS
// FULL_JDK
// TRUST_REPORT

import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>longThenFinally<!>(x: Int): Int {
    postconditions<Int> { it == x }
    <!DEPRECATED_IDENTITY_EQUALS, UNSUPPORTED_FEATURE!>x === x<!>
    try {
        refute(false)
    } finally {
        refute(false)
    }
    return x
}

fun <!VIPER_TEXT!>identityOperands<!>(a: Any?, b: Any?): Int {
    postconditions<Int> { it == 2 }
    var state = 0
    <!UNSUPPORTED_FEATURE!>run { state = 1; a } === run { verify(state == 1); state = 2; b }<!>
    return state
}

fun <!VIPER_TEXT!>wrongIdentityOperandOrder<!>(a: Any?, b: Any?) {
    var state = 0
    <!UNSUPPORTED_FEATURE!>run { state = 1; a } === run { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>state == 0<!>); b }<!>
}

fun <!VIPER_TEXT!>wrongBoxingCatch<!>(a: Int, b: Any) {
    var state = 0
    try {
        <!IMPLICIT_BOXING_IN_IDENTITY_EQUALS, UNSUPPORTED_FEATURE!>a === run { state = 1; b }<!>
    } catch (e: OutOfMemoryError) {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>state == 1<!>)
    }
}

fun <!VIPER_TEXT!>wrongRightBoxingCatch<!>(a: Any, b: Int) {
    var state = 0
    try {
        <!IMPLICIT_BOXING_IN_IDENTITY_EQUALS, UNSUPPORTED_FEATURE!>a === run { state = 1; b }<!>
    } catch (e: OutOfMemoryError) {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>state == 0<!>)
    }
}

fun <!VIPER_TEXT!>wrongIdentityOperandDivision<!>(d: Int, x: Any?) {
    <!IMPLICIT_BOXING_IN_IDENTITY_EQUALS, UNSUPPORTED_FEATURE!>(<!DIVISION_BY_ZERO!>1 / d<!>) === x<!>
}

fun <!VIPER_TEXT!>wrongIdentityResult<!>(a: Any?, b: Any?): Boolean {
    postconditions<Boolean> { it }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return <!UNSUPPORTED_FEATURE!>a === b<!><!>
}

fun <!VIPER_TEXT!>wrongFloatIdentity<!>() {
    val n = 1.0
    val boxed: Any = n
    if (<!IMPLICIT_BOXING_IN_IDENTITY_EQUALS, UNSUPPORTED_FEATURE!>boxed !== n<!>) verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>)
}

fun <!VERIFICATION_SKIPPED!>identityWithNonLocalReturn<!>(a: Any?, b: Any?, early: Boolean): Int {
    postconditions<Int> { it == 0 }
    <!UNSUPPORTED_FEATURE!>run { if (early) return 1; a } === b<!>
    return 0
}

fun <!VERIFICATION_SKIPPED!>identityWithLoopBreak<!>(a: Any?, b: Any?, early: Boolean): Int {
    postconditions<Int> { it == 0 }
    while (true) {
        <!UNSUPPORTED_FEATURE!>(if (early) break else a) === b<!>
        return 0
    }
    return 1
}
