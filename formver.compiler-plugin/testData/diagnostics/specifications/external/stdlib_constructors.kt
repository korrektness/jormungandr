// FULL_JDK
// WITH_STDLIB
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/Iterable.kt
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/Collections.kt
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/AssociativeCollections.kt

import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>listVararg<!>(a: Int, b: Int) {
    val list = listOf(a, b)
    verify(list.size == 2)
}

fun <!VIPER_TEXT!>listSpread<!>(source: @Unique Array<Int>) {
    preconditions { source.size == 3 }
    val list = listOf(*source)
    verify(list.size == 3)
}

fun <!VIPER_TEXT!>listNotNull<!>(a: Int, b: Int?) {
    val one = listOfNotNull(a)
    verify(one.size == 1 && one[0] == a)
    val maybe = listOfNotNull(b)
    verify((b == null) == maybe.isEmpty())
    val several = listOfNotNull(a, b)
    verify(several.size <= 2)
}

fun <!VIPER_TEXT!>sets<!>(a: Int, b: Int) {
    val empty = emptySet<Int>()
    verify(empty.isEmpty())
    val set = setOf(a, b)
    verify(set.size >= 1 && set.size <= 2)
}

fun <!VIPER_TEXT!>maps<!>(a: Int, b: Int) {
    val empty = emptyMap<Int, Int>()
    verify(empty.isEmpty())
    val single = mapOf(<!OPAQUE_CALL!>a to b<!>)
    verify(single.size == 1)
    val several = mapOf(<!OPAQUE_CALL!>a to b<!>, <!OPAQUE_CALL!>b to a<!>)
    verify(several.size >= 1 && several.size <= 2)
}

fun <!VIPER_TEXT!>varargElementsUnknown<!>() {
    val list = listOf(1, 2)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>list[0] == 1<!>)
}

fun <!VIPER_TEXT!>repeatedSetElements<!>(a: Int) {
    val set = setOf(a, a)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>set.size == 2<!>)
}
