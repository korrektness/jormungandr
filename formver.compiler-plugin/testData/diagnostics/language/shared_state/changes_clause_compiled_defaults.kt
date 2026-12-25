// DIAGNOSTIC_KINDS
// WITH_STDLIB
// EXTERNAL_SPEC: formver.compiler-plugin/testData/support/specifications/effectfulDefaultSpecs.kt
// EXTERNAL_TEST_LIBRARY: formver.compiler-plugin/testData/support/libraries/effectfulDefaults.kt

import external.effects.firstOf
import org.jetbrains.kotlin.formver.plugin.*

<!UNSUPPORTED_FEATURE!>class Omitting(a: IntArray) { val first = firstOf(a) }<!>
<!VIPER_TEXT!>class Giving<!>(a: IntArray) { val first = firstOf(a, 2) }

fun <!VIPER_TEXT!>constructsOmitting<!>(a: IntArray) {
    postconditions<Unit> { changes() }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>Omitting(a)<!>
}

fun <!VIPER_TEXT!>constructsGiving<!>(a: IntArray) {
    postconditions<Unit> { changes() }
    Giving(a)
}

fun <!VIPER_TEXT!>omits<!>(a: IntArray): Int {
    postconditions<Int> { changes() }
    return <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>firstOf(a)<!>
}
