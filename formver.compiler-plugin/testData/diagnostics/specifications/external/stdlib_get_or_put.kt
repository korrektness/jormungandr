// DIAGNOSTIC_KINDS
// FULL_JDK
// TRUST_REPORT
// WITH_STDLIB
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/Iterable.kt
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/Collections.kt
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/AssociativeCollections.kt
import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>getOrPutKeeps<!>(m: @Unique @Borrowed MutableMap<Int, Int>, a: Int, b: Int): Int {
    preconditions { a != b }
    postconditions<Int> { r -> m[a] == r; m[b] == old(m[b]); (old(m[a]) != null) implies (r == old(m[a])) }
    val r = m.getOrPut(a) { 7 }
    refute(false)
    return r
}

fun <!VIPER_TEXT!>getOrPutNullValue<!>(m: @Unique @Borrowed MutableMap<Int, Int?>, a: Int) {
    m.put(a, null)
    val r = m.getOrPut(a) { 7 }
    verify(r == 7 && m[a] == 7 && m.size == old(m.size) + (if (old(m.containsKey(a))) 0 else 1))
}

fun <!VIPER_TEXT!>getOrPutMayInsert<!>(m: @Unique @Borrowed MutableMap<Int, Int>, a: Int) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    postconditions<Unit> { m[a] == old(m[a]) }
    m.getOrPut(a) { 7 }
}<!>

<!VIPER_TEXT!>class Cache<!>(val entries: @Unique MutableMap<Int, Int>) {
    @Unique @Borrowed fun <!VIPER_TEXT!>load<!>(key: Int, other: Int) {
        preconditions { key != other }
        postconditions<Unit> { entries[other] == old(entries[other]) }
        entries.getOrPut(key) { key }
    }
}

fun <!VIPER_TEXT!>namedArguments<!>(m: @Unique @Borrowed MutableMap<Int, Int>, a: Int, b: Int): Int {
    preconditions { a != b }
    postconditions<Int> { r -> m[a] == r; m[b] == old(m[b]) }
    return m.getOrPut(defaultValue = { 7 }, key = a)
}
