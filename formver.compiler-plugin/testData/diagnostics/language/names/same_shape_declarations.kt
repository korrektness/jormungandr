// DIAGNOSTIC_KINDS
// FILE: first.kt
package names

import org.jetbrains.kotlin.formver.plugin.*

@Pure
private fun <!VIPER_TEXT!>hidden<!>(): Int = 1

@Pure
fun <!VIPER_TEXT!>firstHidden<!>(): Int = hidden()

@Pure
private val hiddenValue: Int <!VIPER_TEXT!>get<!>() = 1

@Pure
fun <!VIPER_TEXT!>firstHiddenValue<!>(): Int = hiddenValue

private fun <!VIPER_TEXT!>promised<!>(): Int {
    postconditions<Int> { it == 1 }
    return 1
}

internal <!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>firstPromised<!>(): Int = promised()

// FILE: second.kt
package names

import org.jetbrains.kotlin.formver.plugin.*

@Pure
private fun <!VIPER_TEXT!>hidden<!>(): Int = 2

@Pure
private val hiddenValue: Int <!VIPER_TEXT!>get<!>() = 2

private fun <!VIPER_TEXT!>promised<!>(): Int {
    postconditions<Int> { it == 2 }
    return 2
}

fun <!VIPER_TEXT!>privateFunctions<!>() {
    verify(firstHidden() == 1, hidden() == 2)
}

fun <!VIPER_TEXT!>privateFunctionsConfused<!>() {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>firstHidden() == hidden()<!>)
}

fun <!VIPER_TEXT!>privateGettersConfused<!>() {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>firstHiddenValue() == hiddenValue<!>)
}

fun <!VIPER_TEXT!>privateContracts<!>() {
    val first = firstPromised()
    val second = promised()
    verify(first == 1, second == 2)
}

fun <!VIPER_TEXT!>privateContractsConfused<!>() {
    val first = firstPromised()
    val second = promised()
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>first == second<!>)
}

@Pure
@JvmName("sizeOfInts")
fun <!VIPER_TEXT!>tag<!>(values: List<Int>): Int = 1

@Pure
@JvmName("sizeOfStrings")
fun <!VIPER_TEXT!>tag<!>(values: List<String>): Int = 2

fun <!VIPER_TEXT!>overloads<!>(ints: List<Int>, strings: List<String>) {
    verify(tag(ints) == 1, tag(strings) == 2)
}

fun <!VIPER_TEXT!>overloadsConfused<!>(ints: List<Int>, strings: List<String>) {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>tag(ints) == tag(strings)<!>)
}

@Pure
val List<Int>.mark: Int
    @JvmName("markOfInts") <!VIPER_TEXT!>get<!>() = 1

@Pure
val List<String>.mark: Int
    @JvmName("markOfStrings") <!VIPER_TEXT!>get<!>() = 2

fun <!VIPER_TEXT!>extensionGettersConfused<!>(ints: List<Int>, strings: List<String>) {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>ints.mark == strings.mark<!>)
}
