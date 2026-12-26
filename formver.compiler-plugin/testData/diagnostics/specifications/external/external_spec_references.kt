// FULL_JDK
// EXTERNAL_SPEC: formver.compiler-plugin/testData/support/specifications/externalCounterSpecs.kt
// EXTERNAL_TEST_LIBRARY: formver.compiler-plugin/testData/support/libraries/externalLibrary.kt

import external.models.*

fun <!VIPER_TEXT!>forbiddenCall<!>(): Int = <!EXTERNAL_SPEC_REFERENCE!>twiceModel(3)<!>
fun <!VIPER_TEXT!>forbiddenType<!>(value: <!EXTERNAL_SPEC_REFERENCE!>CounterModel<!>): <!EXTERNAL_SPEC_REFERENCE!>CounterModel<!> = value
val <!VERIFICATION_SKIPPED!>forbiddenReference<!> = <!EXTERNAL_SPEC_REFERENCE, UNSUPPORTED_FEATURE!>::twiceModel<!>
