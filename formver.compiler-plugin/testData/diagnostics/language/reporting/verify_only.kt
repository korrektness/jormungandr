// VERIFY_ONLY: **/selected.kt
// FILE: selected.kt
import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>usesContract<!>(n: Int): Int {
    preconditions { n > 0 && n < 100 }
    postconditions<Int> { it > n }
    return trusted(n)
}

fun <!VIPER_TEXT!>breaksPrecondition<!>(): Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>trusted(-1)<!>

fun <!VIPER_TEXT!>usesHiddenBody<!>() {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>hiddenBody(1) == 1<!>)
}

fun <!VIPER_TEXT!>readsLegacyClass<!>(box: Box): Int {
    val value = box.value
    verify(value == box.value)
    return value
}

fun <!VIPER_TEXT!>wrong<!>(n: Int) {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n > 0<!>)
}

// FILE: legacy.kt
import org.jetbrains.kotlin.formver.plugin.*

fun trusted(n: Int): Int {
    preconditions { n > 0 }
    postconditions<Int> { it > n }
    return 0
}

@Pure
fun hiddenBody(n: Int): Int = n

class Box(val value: Int) {
    fun wrongInClass() {
        verify(value > 0)
    }
}

fun wrongButNotSelected(n: Int) {
    verify(n > 0)
    <!DIVISION_BY_ZERO!>n / 0<!>
}

fun ownershipIsNotChecked(items: List<Int>): @Immutable List<Int> = items

fun wrongInNestedCode(values: IntArray) {
    fun local(n: Int) { values[n] = 1 }
    val lambda = { n: Int -> values[n] = 1 }
    local(-1)
    lambda(-1)
}

val topLevel = { n: Int -> verify(n > 0) }

class WrongInitializer(val values: IntArray) {
    val first = values[-1]
    init { verify(false) }
}
