// DIAGNOSTIC_KINDS
// WITH_STDLIB
// EXTERNAL_SPEC: formver.compiler-plugin/testData/support/specifications/externalMapSpecs.kt
import org.jetbrains.kotlin.formver.plugin.*

fun <K> <!VIPER_TEXT!>userModelGetOrPut<!>(values: @Unique @Borrowed MutableMap<K, Int>, key: K) {
    preconditions { values.get(key) == 3 }
    val found = values.getOrPut(key) { 7 }
    verify(found == 3)
}
