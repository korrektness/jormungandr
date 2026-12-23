// DIAGNOSTIC_KINDS
// WITH_STDLIB
// EXTERNAL_SPEC: formver.compiler-plugin/testData/support/specifications/externalPartialMapSpecs.kt
import org.jetbrains.kotlin.formver.plugin.*

fun <K> <!VIPER_TEXT!>partialModelGetOrPut<!>(values: @Unique @Borrowed MutableMap<K, Int>, key: K) {
    values.getOrPut(key) { 7 }
    verify(values.containsKey(key))
}
