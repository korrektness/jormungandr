// DIAGNOSTIC_KINDS
// WITH_STDLIB
// EXTERNAL_SPEC: formver.compiler-plugin/testData/support/specifications/externalSetSpecs.kt
import org.jetbrains.kotlin.formver.plugin.*

data <!VIPER_TEXT!>class Key<!>(var n: Int)

fun <T> <!VIPER_TEXT!>userModelQuery<!>(values: @Unique @Borrowed Set<T>, value: T) {
    preconditions { values.contains(value) }
    val found = values.contains(value)
    verify(found)
}

fun <!VIPER_TEXT!>staleImmutable<!>(values: @Immutable Set<Key>, k: Key) {
    val before = values.contains(k)
    verify(values.contains(k) == before)
    k.n = 5
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>values.contains(k) == before<!>)
}

fun <!VIPER_TEXT!>staleOwned<!>(values: @Unique @Borrowed Set<Key>, k: Key) {
    val before = values.contains(k)
    k.n = 5
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>values.contains(k) == before<!>)
}
