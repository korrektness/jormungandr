// DIAGNOSTIC_KINDS
// FULL_JDK
import java.util.concurrent.atomic.AtomicReference
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var n: Int)

<!VIPER_TEXT!>class Holder<!>(var cell: @Unique Cell)

open <!VIPER_TEXT!>class Base<!>(val cell: Cell, val value: Int)

open <!VIPER_TEXT!>class Keeping<!>(val value: Int, val holder: Holder)

open <!VIPER_TEXT!>class Owning<!>(val cell: @Unique Cell)

open <!VIPER_TEXT!>class Reading<!>(c: @Borrowed Cell, val before: Int) { init { c.n = before + 1 } }

open <!VIPER_TEXT!>class Writing<!>(val before: Int, c: @Unique @Borrowed Cell) { init { c.n = before + 1 } }

<!VIPER_TEXT!>object SuperCall<!> {
    <!VIPER_TEXT!>class verifies<!>(a: Cell) : Base(a, 1) { init { verify(cell === a) } }
    <!VIPER_TEXT!>class conditional<!>(c: Boolean, a: Cell, b: Cell) : Base(if (c) a else b, 1) { init { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>cell === a<!>) } }
    <!VIPER_TEXT!>class borrowed<!><!VERIFICATION_SKIPPED!>(a: @Borrowed Cell)<!> : Base(<!LOCALITY_MISMATCH!>a<!>, 1)
    <!VIPER_TEXT!>class moved<!><!VERIFICATION_SKIPPED!>(a: @Unique Cell, h: @Unique Holder)<!> : Base(a, run { h.cell = a; 1 }) { init { cell.n = 5; verify(<!UNSUPPORTED_OWNERSHIP!>h.cell.n<!> == 4) } }
    <!VIPER_TEXT!>class NullArgument<!>(ref: AtomicReference<Cell>) : Base(<!OPAQUE_CALL!>ref.get()<!>, 1)
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Cell>) { var thrown = false; try { NullArgument(ref) } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    <!VIPER_TEXT!>class kept<!><!VERIFICATION_SKIPPED!>(a: @Unique Cell)<!> : Base(a, 1) { init { cell.n = 5; verify(<!UNSUPPORTED_OWNERSHIP!>a.n<!> == 4) } }
    <!VIPER_TEXT!>class keptWithoutField<!><!VERIFICATION_SKIPPED!>(h: @Unique Holder, g: @Unique Holder)<!> : Keeping(run { g.cell = h.cell; 1 }, <!ESCAPE_UNIQUENESS_INCONSISTENCY!>h<!>) { init { g.cell.n = 1; holder.cell.n = 2; verify(g.cell.n == 1) } }
    <!VIPER_TEXT!>class givenVerifies<!>(a: @Unique Cell) : Owning(a) { init { cell.n = 4; verify(cell.n == 4) } }
    <!VIPER_TEXT!>class given<!><!VERIFICATION_SKIPPED!>(a: @Unique Cell)<!> : Owning(a) { init { <!UNSUPPORTED_OWNERSHIP!>a.n = 5<!>; cell.n = 4; verify(a.n == 5) } }
    <!VIPER_TEXT!>class lent<!>(a: Cell) : Reading(a, a.n) { init { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.n == before<!>) } }
    <!VIPER_TEXT!>class lentOwned<!><!VERIFICATION_SKIPPED!>(a: @Unique Cell)<!> : Writing(a.n, a) { init { verify(<!UNSUPPORTED_OWNERSHIP!>a.n<!> == before) } }
}

<!VIPER_TEXT!>object ThisCall<!> {
    <!VIPER_TEXT!>class verifies<!>(val cell: Cell) { constructor(a: Cell, v: Int) : this(a) { verify(cell === a) } }
    <!VIPER_TEXT!>class conditional<!>(val cell: Cell) { constructor(c: Boolean, a: Cell, b: Cell) : this(if (c) a else b) { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>cell === a<!>) } }
    <!VIPER_TEXT!>class borrowed<!>(val cell: Cell) { <!VERIFICATION_SKIPPED!>constructor(a: @Borrowed Cell, v: Int) : this(<!LOCALITY_MISMATCH!>a<!>)<!> }
    <!VIPER_TEXT!>class moved<!>(val cell: Cell, v: Int) { <!VERIFICATION_SKIPPED!>constructor(a: @Unique Cell, h: @Unique Holder) : this(a, run { h.cell = a; 1 }) { cell.n = 5; verify(<!UNSUPPORTED_OWNERSHIP!>h.cell.n<!> == 4) }<!> }
    <!VIPER_TEXT!>class NullArgument<!>(val cell: Cell) { constructor(ref: AtomicReference<Cell>) : this(<!OPAQUE_CALL!>ref.get()<!>) }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Cell>) { var thrown = false; try { NullArgument(ref) } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    <!VIPER_TEXT!>class kept<!>(val cell: Cell) { <!VERIFICATION_SKIPPED!>constructor(a: @Unique Cell, v: Int) : this(a) { cell.n = 5; verify(<!UNSUPPORTED_OWNERSHIP!>a.n<!> == 4) }<!> }
    <!VIPER_TEXT!>class keptWithoutField<!>(val value: Int, val holder: Holder) { <!VERIFICATION_SKIPPED!>constructor(h: @Unique Holder, g: @Unique Holder) : this(run { g.cell = h.cell; 1 }, <!ESCAPE_UNIQUENESS_INCONSISTENCY!>h<!>) { g.cell.n = 1; holder.cell.n = 2; verify(g.cell.n == 1) }<!> }
}

<!VIPER_TEXT!>object AnonymousSuperCall<!> {
    fun <!VIPER_TEXT!>make<!>(): @Unique Cell { postconditions<Cell> { it.n == 4 }; return Cell(4) }

    fun <!VIPER_TEXT!>verifies<!>(a: Cell) { val o = object : Base(a, 1) { }; verify(o.value == 1) }
    fun <!VIPER_TEXT!>conditional<!>(c: Boolean, a: Cell, b: Cell) { val o = object : Base(if (c) a else b, 1) { }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>o.cell === a<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Cell) { <!INVALID_UNIQUENESS_CAPTURE!>object<!> : Base(<!INVALID_LOCALITY_CAPTURE, LOCALITY_MISMATCH!>a<!>, 1) { } }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>moved<!>(h: @Unique Holder) { val a = make(); val o = <!INVALID_UNIQUENESS_CAPTURE, INVALID_UNIQUENESS_CAPTURE!>object<!> : Base(a, run { h.cell = a; 1 }) { }; o.cell.n = 5; verify(h.cell.n == 4) }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Cell>) { val x = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { object : Base(x, 1) { } } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>() { val a = make(); val o = <!INVALID_UNIQUENESS_CAPTURE!>object<!> : Base(a, 1) { }; o.cell.n = 5; verify(a.n == 4) }
}

@Pure fun <!VIPER_TEXT!>positive<!>(value: Int): Boolean = value > 0

@Pure fun <!VIPER_TEXT!>present<!>(cell: Cell?): Boolean = cell != null

<!VIPER_TEXT!>object ClassLaw<!> {
    <!VIPER_TEXT!>class verifies<!>(val value: Int) { init { require(value > 0) }; @Law @Pure fun law() = positive(value) }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!><!VIPER_TEXT!>class conditional<!>(val c: Boolean, val value: Int) { init { require(value > 0) }; @Law @Pure fun law() = positive(if (c) value else 0) }<!>
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!><!VIPER_TEXT!>class nullPlatform<!>(ref: AtomicReference<Cell>) { val cell = <!OPAQUE_CALL!>ref.get()<!>; @Law @Pure fun law() = present(cell) }<!>
}

interface Part

<!VIPER_TEXT!>class PartCell<!>(var n: Int) : Part

fun <!VIPER_TEXT!>part<!>(value: Int): Part { preconditions { value > 0 }; return PartCell(value) }

<!VIPER_TEXT!>object SuperinterfaceDelegate<!> {
    <!VIPER_TEXT!>class verifies<!>(a: @Unique Cell) : Part by part(1) { init { a.n = 4; verify(a.n == 4) } }
    <!VIPER_TEXT!>class conditional<!>(c: Boolean, a: @Unique PartCell, b: @Unique PartCell) : Part by (if (c) a else b) { init { a.n = 5; b.n = 4; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.n == 4<!>) } }
    <!VIPER_TEXT!>class borrowed<!><!VERIFICATION_SKIPPED!>(a: @Borrowed PartCell)<!> : Part by <!INVALID_LOCALITY_CAPTURE!>a<!>
    class nullPlatform(ref: AtomicReference<PartCell>) : Part by <!UNSUPPORTED_FEATURE!>ref.get()<!>
    <!VIPER_TEXT!>class kept<!><!VERIFICATION_SKIPPED!>(a: @Unique PartCell)<!> : Part by a { init { <!UNSUPPORTED_OWNERSHIP!>a.n = 5<!>; verify(a.n == 4) } }
}
