// DIAGNOSTIC_KINDS
// WITH_STDLIB
// EXTERNAL_SPEC: formver.compiler-plugin/testData/support/specifications/externalGaugeSpecs.kt
// EXTERNAL_TEST_LIBRARY: formver.compiler-plugin/testData/support/libraries/externalLibrary.kt

import org.jetbrains.kotlin.formver.plugin.*
import external.library.*

<!VIPER_TEXT!>class Positive<!> : Gauge {
    override fun <!VIPER_TEXT!>read<!>(): Int = 1
}

<!VIPER_TEXT!>class Negative<!> : Gauge {
    override fun <!VIPER_TEXT!>read<!>(): Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>-1<!>
}

<!VIPER_TEXT!>class Throwing<!> : Gauge {
    override fun <!VIPER_TEXT!>read<!>(): Int = <!THROWS_CONDITION_NOT_ESTABLISHED!>throw <!THROWS_CONDITION_NOT_ESTABLISHED!>IllegalStateException()<!><!>
}

<!VIPER_TEXT!>class WeakerPromise<!> : Gauge {
    override fun <!OVERRIDE_NOT_REFINING, VIPER_TEXT!>read<!>(): Int {
        postconditions<Int> { result -> result >= 0 }
        throwsOnlyIf { false }
        return 0
    }
}

open <!VIPER_TEXT!>class Raw<!> {
    fun <!VIPER_TEXT!>read<!>(): Int = -1
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!><!VIPER_TEXT!>class InheritsNegative<!> : Raw(), Gauge<!>

fun <!VIPER_TEXT!>reads<!>(gauge: Gauge) {
    throwsOnlyIf { false }
    val result = gauge.read()
    verify(result > 0)
}
