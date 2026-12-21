// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var n: Int)

open <!VIPER_TEXT!>class Shape<!>(var n: Int)

<!VIPER_TEXT!>class Square<!>(n: Int, var extra: Int) : Shape(n)

@Pure
fun <!VERIFICATION_SKIPPED!>pureRead<!>(cell: Cell): Int = <!UNSUPPORTED_OWNERSHIP!>cell.n<!>

@Pure
fun <!VERIFICATION_SKIPPED!>pureContract<!>(cell: Cell): Int {
    preconditions { <!UNSUPPORTED_OWNERSHIP!>cell.n<!> == 1 }
    return 0
}

fun <!VERIFICATION_SKIPPED!>throwing<!>(cell: Cell) {
    throwsOnlyIf { <!UNSUPPORTED_OWNERSHIP!>cell.n<!> == 1 }
}

fun <!VERIFICATION_SKIPPED!>quantified<!>() {
    postconditions<Unit> { forAll<Cell> { <!UNSUPPORTED_OWNERSHIP!>it.n<!> == <!UNSUPPORTED_OWNERSHIP!>it.n<!> } }
}

fun <!VIPER_TEXT!>quantifiedIndices<!>(cell: Cell) {
    preconditions { forAll<Int> { (it == cell.n) implies (it >= 0) } }
    verify(cell.n >= 0)
}

<!UNSUPPORTED_OWNERSHIP!>fun <!VERIFICATION_SKIPPED!>measured<!>(cell: Cell) {
    preconditions { decreases(cell.n) }
    if (cell.n > 0) {
        cell.n -= 1
        measured(cell)
    }
}<!>

fun <!VERIFICATION_SKIPPED!>variant<!>(cell: Cell) {
    <!UNSUPPORTED_OWNERSHIP!>while (cell.n > 0) {
        loopInvariants { decreases(cell.n) }
        cell.n -= 1
    }<!>
}

fun <!VERIFICATION_SKIPPED!>downcastOwned<!>(shape: @Unique @Borrowed Shape) {
    postconditions<Unit> { <!UNSUPPORTED_OWNERSHIP!>(shape as Square).extra<!> == 1 }
}

fun <!VIPER_TEXT!>downcastOwnedBody<!>(shape: @Unique @Borrowed Shape) {
    if (shape is Square) {
        val extra = (shape <!USELESS_CAST!>as Square<!>).extra
        val again = (shape <!USELESS_CAST!>as Square<!>).extra
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>extra == again<!>)
    }
}

fun <!VERIFICATION_SKIPPED!>consumed<!>(cell: @Unique Cell) {
    postconditions<Unit> { <!UNSUPPORTED_OWNERSHIP!>cell.n<!> == 1 }
    cell.n = 1
}

<!VIPER_TEXT!>class Guard<!>(val cell: Cell) {
    @Synchronized
    fun <!VERIFICATION_SKIPPED!>locked<!>() {
        postconditions<Unit> { <!UNSUPPORTED_OWNERSHIP!>cell.n<!> == old(<!UNSUPPORTED_OWNERSHIP!>cell.n<!>) }
    }
}

<!VIPER_TEXT!>class VolatileCell<!>(@Volatile var n: Int)

fun <!VERIFICATION_SKIPPED!>volatileContract<!>(cell: VolatileCell) {
    postconditions<Unit> { <!UNSUPPORTED_OWNERSHIP!>cell.n<!> == 1 }
    cell.n = 1
}

fun <!VERIFICATION_SKIPPED!>choice<!>(b: Boolean, left: Cell, right: Cell) {
    postconditions<Unit> { <!UNSUPPORTED_OWNERSHIP!>(if (b) left else right).n<!> == 1 }
}
