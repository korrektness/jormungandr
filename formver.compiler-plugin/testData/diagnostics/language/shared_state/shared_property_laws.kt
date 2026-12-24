// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var n: Int)

@Pure
fun <!VIPER_TEXT!>readCell<!>(cell: Cell): Int = cell.n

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
fun Cell.<!VIPER_TEXT!>read<!>(): Int = n

@Pure
val Cell.current: Int
    <!VIPER_TEXT!>get<!>() = n

<!VIPER_TEXT!>object Helper<!> {
    @Pure
    fun <!VIPER_TEXT!>read<!>(cell: Cell): Int = cell.n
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

<!VIPER_TEXT!>class Counted<!>(@LawBound var n: Int) {
    @Pure
    fun <!VIPER_TEXT!>member<!>(): Int = n
}

@Pure
fun Counted.<!VIPER_TEXT!>extension<!>(): Int = n

@Pure
val Counted.getter: Int
    <!VIPER_TEXT!>get<!>() = n

<!VIPER_TEXT!>class OwnedMemberLaw<!>(val child: @Unique Counted) {
    @Law
    @Pure
    fun positive(): Boolean = <!INVALID_LAW!>child.member()<!> > 0
}

<!VIPER_TEXT!>class OwnedExtensionLaw<!>(val child: @Unique Counted) {
    @Law
    @Pure
    fun positive(): Boolean = <!INVALID_LAW!>child.extension()<!> > 0
}

<!VIPER_TEXT!>class OwnedGetterLaw<!>(val child: @Unique Counted) {
    @Law
    @Pure
    fun positive(): Boolean = <!INVALID_LAW!>child.getter<!> > 0
}

<!VIPER_TEXT!>class ForwardingLaw<!>(val cell: Cell) {
    @Law
    @Pure
    fun positive(): Boolean = <!INVALID_LAW!>forward(cell)<!> > 0
}
