// FULL_JDK
// WITH_STDLIB
// BUNDLED_SPECS

import org.jetbrains.kotlin.formver.plugin.*


fun <!VIPER_TEXT!>empty_list_expr_get<!>() {
    val s = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>emptyList<Int>()[0]<!>
}

fun <!VIPER_TEXT!>empty_list_get<!>() {
    val myList: List<Int> = emptyList()
    val s = <!UNCHECKED_LIBRARY_CALL!>myList[0]<!>
}

fun <!VIPER_TEXT!>unsafe_last<!>(l: @Unique @Borrowed List<Int>) : Int {
    return <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>l[l.size - 1]<!>
}

fun <!VIPER_TEXT!>add_get<!>(l: @Unique @Borrowed MutableList<Int>) {
    l.add(1)
    val n = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>l[1]<!>
}

fun <!VIPER_TEXT!>empty_list_sub<!>() {
    val l = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>emptyList<Int>().subList(0, 1)<!>
}

fun <!VIPER_TEXT!>empty_list_sub_negative<!>() {
    val l = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>emptyList<Int>().subList(-1, 1)<!>
}
