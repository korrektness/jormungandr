// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var n: Int)

@Pure
fun <!VERIFICATION_SKIPPED!>readCell<!>(cell: Cell): Int = <!UNSUPPORTED_OWNERSHIP!>cell.n<!>

<!VIPER_TEXT!>class DirectLaw<!>(val cell: Cell) {
    @Law
    @Pure
    fun positive(): Boolean = <!INVALID_LAW!>cell.n<!> > 0
}

<!VIPER_TEXT!>class IndirectLaw<!>(val cell: Cell) {
    @Law
    @Pure
    fun positive(): Boolean = <!INVALID_LAW!>readCell(cell)<!> > 0
}

fun <!VIPER_TEXT!>useIndirect<!>(owner: @Unique IndirectLaw, cell: Cell) {
    cell.n = 1
    verify(cell.n == 1)
}

@Pure
fun Cell.<!VERIFICATION_SKIPPED!>read<!>(): Int = <!UNSUPPORTED_OWNERSHIP!>n<!>

@Pure
val Cell.current: Int
    <!VERIFICATION_SKIPPED!>get<!>() = <!UNSUPPORTED_OWNERSHIP!>n<!>

<!VIPER_TEXT!>object Helper<!> {
    <!VIPER_VERIFICATION_ERROR!>@Pure
    fun <!VERIFICATION_SKIPPED!>read<!>(cell: Cell): Int = <!UNSUPPORTED_OWNERSHIP!>cell.n<!><!>
}

@Pure
fun <!VIPER_TEXT!>forward<!>(cell: Cell): Int = Helper.read(cell)

<!VIPER_TEXT!>class ExtensionLaw<!>(val cell: Cell) {
    @Law
    @Pure
    fun positive(): Boolean = <!INVALID_LAW!>cell.read()<!> > 0
}

<!VIPER_TEXT!>class GetterLaw<!>(val cell: Cell) {
    @Law
    @Pure
    fun positive(): Boolean = <!INVALID_LAW!>cell.current<!> > 0
}

<!VIPER_TEXT!>class ForwardingLaw<!>(val cell: Cell) {
    @Law
    @Pure
    fun positive(): Boolean = <!INVALID_LAW!>forward(cell)<!> > 0
}
