// DIAGNOSTIC_KINDS
// LANGUAGE: +MultiPlatformProjects

// MODULE: common
// FILE: common.kt
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var n: Int)

@OnlyRunsArgument
expect fun <!VIPER_TEXT!>runs<!>(action: () -> Unit)

<!VIPER_TEXT!>object OnlyRunsArgumentCall<!> {
    fun <!VIPER_TEXT!>make<!>(): @Unique Cell { postconditions<Cell> { it.n == 4 }; return Cell(4) }
    fun <!VIPER_TEXT!>consume<!>(cell: @Unique Cell) { }

    fun <!VIPER_TEXT!>verifies<!>(a: Cell) { a.n = 4; runs { a.n = 5 }; verify(a.n == 4 || a.n == 5) }
    fun <!VIPER_TEXT!>conditional<!>(c: Boolean, a: Cell, b: Cell) { a.n = 4; runs { val x = if (c) a else b; x.n = 5 }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.n == 4<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Cell) { runs <!INVALID_UNIQUENESS_CAPTURE, LOCALITY_MISMATCH!>{ a.n = 5 }<!> }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>() { val a = make(); runs { a.n = 5 }; consume(<!UNIQUENESS_MISMATCH!>a<!>) }
}

// MODULE: jvm()()(common)
// FILE: jvm.kt
import org.jetbrains.kotlin.formver.plugin.*

@OnlyRunsArgument
actual fun <!VIPER_TEXT!>runs<!>(action: () -> Unit) = action()
