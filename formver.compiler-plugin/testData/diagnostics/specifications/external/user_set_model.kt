// DIAGNOSTIC_KINDS
// WITH_STDLIB
// EXTERNAL_SPEC: formver.compiler-plugin/testData/support/specifications/externalSetSpecs.kt
import org.jetbrains.kotlin.formver.plugin.*

fun <T> <!VIPER_TEXT!>userModelQuery<!>(values: @Unique @Borrowed Set<T>, value: T) {
    preconditions { values.contains(value) }
    val found = values.contains(value)
    verify(found)
}
