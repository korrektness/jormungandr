// DIAGNOSTIC_KINDS
// TRUST_REPORT
// FILE: quiet.kt
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Counter<!>(var n: Int)

<!VIPER_TEXT!>object Shared<!> {
    val counter = Counter(0)
    var started = 0
    init { started = 1 }
}

<!VIPER_TEXT!>enum class Quiet<!>(val size: Int) { SMALL(1), LARGE(2) }

const val LIMIT = 3
val <!VIPER_TEXT!>cells<!> = arrayOfNulls<Any?>(LIMIT)

// FILE: assigning.kt
val <!VIPER_TEXT!>assigning<!> = if (true) { Shared.counter.n = 1; 0 } else 0

// FILE: calling.kt
fun <!VIPER_TEXT!>touch<!>(): Int {
    Shared.counter.n = 1
    return 1
}

val <!VIPER_TEXT!>calling<!> = touch()

// FILE: uses.kt
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>object Registry<!> {
    val marker = 0
    init { Shared.counter.n = 1 }
}

<!VIPER_TEXT!>class WithCompanion<!> {
    companion <!VIPER_TEXT!>object<!> {
        init { Shared.counter.n = 1 }
    }
}

<!VIPER_TEXT!>enum class Loud<!>(c: Counter) {
    ONE(Shared.counter);
    init { c.n = 1 }
}

fun <!VIPER_TEXT!>bump<!>(c: Counter) {
    postconditions<Unit> { changes(c) }
    c.n = 1
}

fun <!VIPER_TEXT!>callsBump<!>(c: Counter) {
    bump(c)
}

fun <!VIPER_TEXT!>usesNoClause<!>(c: Counter) {
    c.n = 1
}

fun <!VIPER_TEXT!>readsObject<!>(): Int {
    postconditions<Int> { changes() }
    return Registry.marker
}

fun <!VIPER_TEXT!>keepsAtConstruction<!>(c: Counter) {
    val before = c.n
    Counter(1)
    verify(c.n == before)
}

fun <!VIPER_TEXT!>keepsAtFirstUse<!>(c: Counter): Int {
    val before = c.n
    val marker = Registry.marker
    verify(c.n == before)
    return marker
}
