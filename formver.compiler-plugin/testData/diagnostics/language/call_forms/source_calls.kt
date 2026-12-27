// DIAGNOSTIC_KINDS
// FULL_JDK
import java.util.concurrent.atomic.AtomicReference
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var n: Int)

<!VIPER_TEXT!>class Holder<!>(var cell: @Unique Cell)

<!VIPER_TEXT!>class Link<!>(var cell: Cell, val value: Int)

<!VIPER_TEXT!>object OrdinaryCall<!> {
    fun <!VIPER_TEXT!>set<!>(cell: @Borrowed Cell, value: Int) { cell.n = value }
    fun <!VIPER_TEXT!>keep<!>(cell: Cell, value: Int): Link = Link(cell, value)

    fun <!VIPER_TEXT!>verifies<!>(a: @Unique Cell, b: @Unique Cell) { preconditions { b.n == 4 }; set(a, 1); verify(b.n == 4) }
    fun <!VIPER_TEXT!>conditional<!>(c: Boolean, a: @Unique Cell, b: @Unique Cell) { preconditions { a.n == 4 }; set(if (c) a else b, 1); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.n == 4<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Cell) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ keep(<!LOCALITY_MISMATCH!>a<!>, 1) }<!>
    fun <!VIPER_TEXT!>moved<!>(a: @Unique Cell, h: @Unique Holder) { preconditions { a.n == 4 }; set(a, run { h.cell = a; 1 }); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>h.cell.n == 4<!>) }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Cell>) { val x = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { set(x, 1) } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(a: @Unique Cell) { val link = keep(a, 1); link.cell.n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
}

<!VIPER_TEXT!>object NamedAndDefaultArguments<!> {
    fun <!VIPER_TEXT!>consume<!>(index: Int, text: String) { throwsOnlyIf { false } }

    fun <!VIPER_TEXT!>checksBeforeNextArgument<!>(ref: AtomicReference<String>) {
        val text = <!OPAQUE_CALL!>ref.get()<!>
        var index = 0
        try {
            consume(text = text, index = index++)
        } catch (e: Throwable) {
            verify(index == 0)
            verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>index == 1<!>)
        }
    }

    fun <!VIPER_TEXT!>set<!>(spare: Int = 0, cell: @Borrowed Cell, value: Int) { cell.n = value }
    fun <!VIPER_TEXT!>keep<!>(spare: Int = 0, cell: Cell, value: Int): Link = Link(cell, value)

    fun <!VIPER_TEXT!>verifies<!>(a: @Unique Cell, b: @Unique Cell) { preconditions { b.n == 4 }; set(cell = a, value = 1); verify(b.n == 4) }
    fun <!VIPER_TEXT!>conditional<!>(c: Boolean, a: @Unique Cell, b: @Unique Cell) { preconditions { a.n == 4 }; set(cell = if (c) a else b, value = 1); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.n == 4<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Cell) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ keep(cell = <!LOCALITY_MISMATCH!>a<!>, value = 1) }<!>
    fun <!VIPER_TEXT!>moved<!>(a: @Unique Cell, h: @Unique Holder) { preconditions { a.n == 4 }; set(cell = a, value = run { h.cell = a; 1 }); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>h.cell.n == 4<!>) }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Cell>) { val x = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { set(cell = x, value = 1) } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(a: @Unique Cell) { val link = keep(cell = a, value = 1); link.cell.n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
}

<!VIPER_TEXT!>class Shown<!>(var n: Int) {
    override fun <!VIPER_TEXT!>toString<!>(): String { n = 5; return "" }
}

<!VIPER_TEXT!>object Checks<!> {
    fun <!VIPER_TEXT!>verifies<!>(x: Boolean) { require(x); verify(x) }
    fun <!VIPER_TEXT!>conditional<!>(c: Boolean, x: Boolean, y: Boolean) { require(if (c) x else y); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Shown) { error(<!LOCALITY_MISMATCH!>a<!>) }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Boolean>) { val x = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { check(x) } catch (e: NullPointerException) { thrown = true } catch (e: IllegalStateException) { }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    fun <!VERIFICATION_SKIPPED!>kept<!>(a: @Unique Shown) { <!UNSUPPORTED_OWNERSHIP!>try { error(a) } finally { verify(a.n == 4) }<!> }
}

<!VIPER_TEXT!>object Vararg<!> {
    fun <!VIPER_TEXT!>first<!>(vararg cells: Cell): Cell { preconditions { cells.size > 0 }; return cells[0] }

    fun <!VIPER_TEXT!>verifies<!>(a: @Unique Cell, b: @Unique Cell) { preconditions { b.n == 4 }; first(a); verify(b.n == 4) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>conditional<!>(c: Boolean, a: @Unique Cell, b: @Unique Cell) { val r = first(if (c) a else b); r.n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Cell) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ first(<!LOCALITY_MISMATCH!>a<!>) }<!>
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>moved<!>(a: @Unique Cell, h: @Unique Holder) { val r = <!UNSUPPORTED_OWNERSHIP!>first(a, run { h.cell = a; Cell(0) })<!>; r.n = 5; verify(h.cell.n == 4) }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Cell>) { val x = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { first(x) } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(a: @Unique Cell) { val r = first(a); r.n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
}

<!VIPER_TEXT!>object Inline<!> {
    <!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>set<!>(cell: @Borrowed Cell, value: Int) { cell.n = value }
    <!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>keep<!>(cell: Cell, value: Int): Link = Link(cell, value)

    fun <!VIPER_TEXT!>verifies<!>(a: @Unique Cell, b: @Unique Cell) { preconditions { b.n == 4 }; set(a, 1); verify(b.n == 4) }
    fun <!VIPER_TEXT!>conditional<!>(c: Boolean, a: @Unique Cell, b: @Unique Cell) { preconditions { a.n == 4 }; set(if (c) a else b, 1); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.n == 4<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Cell) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ keep(<!LOCALITY_MISMATCH!>a<!>, 1) }<!>
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>moved<!>(a: @Unique Cell, h: @Unique Holder) { preconditions { a.n == 4 }; <!UNSUPPORTED_OWNERSHIP!>set(a, run { h.cell = a; 1 })<!>; verify(h.cell.n == 4) }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Cell>) { val x = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { set(x, 1) } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(a: @Unique Cell) { val link = keep(a, 1); link.cell.n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
}

<!VIPER_TEXT!>object SafeCall<!> {
    fun (@Borrowed Cell).<!VIPER_TEXT!>set<!>(value: Int) { n = value }
    fun Cell.<!VIPER_TEXT!>keep<!>(value: Int): Link = Link(this, value)

    fun <!VIPER_TEXT!>verifies<!>(a: @Unique Cell?, b: @Unique Cell) { preconditions { b.n == 4 }; a?.set(1); verify(b.n == 4) }
    fun <!VIPER_TEXT!>conditional<!>(c: Boolean, a: @Unique Cell, b: @Unique Cell?) { preconditions { a.n == 4 }; (if (c) a else b)?.set(1); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.n == 4<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Cell?) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ <!LOCALITY_MISMATCH!>a<!>?.keep(1) }<!>
    fun <!VIPER_TEXT!>moved<!>(a: @Unique Cell?, h: @Unique Holder) { preconditions { a != null && a.n == 4 && h.cell.n == 4 }; a?.set(run { h.cell = a; 1 }); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>h.cell.n == 4<!>) }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Cell>) { val x = <!OPAQUE_CALL!>ref.get()<!>; var ran = false; x?.keep(run { ran = true; 1 }); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>ran<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(a: @Unique Cell?) { val link = a?.keep(1); if (link != null) link.cell.n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!> == null || a.n == 4) }
}

<!VIPER_TEXT!>object PureCall<!> {
    @Pure fun <!VIPER_TEXT!>read<!>(cell: Cell, value: Int): Int = cell.n + value

    fun <!VIPER_TEXT!>verifies<!>(a: Cell) { a.n = 4; val r = read(a, 1); verify(r == 5) }
    fun <!VIPER_TEXT!>conditional<!>(c: Boolean, a: Cell, b: Cell) { val r = read(if (c) a else b, 0); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == a.n<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Cell) { a.n = 4; val r = read(<!LOCALITY_MISMATCH!>a<!>, 0); a.n = 5; verify(r == a.n) }
    fun <!VIPER_TEXT!>moved<!>(a: @Unique Cell, h: @Unique Holder) { preconditions { a.n == 4 }; val r = read(a, run { h.cell = a; h.cell.n = 5; 0 }); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == 4<!>) }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Cell>) { val x = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { read(x, 1) } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
}

<!VIPER_TEXT!>object PureCallWithoutBody<!> {
    @Pure @NeverVerify fun <!VIPER_TEXT!>same<!>(cell: Cell, value: Int): Cell = cell

    fun <!VIPER_TEXT!>verifies<!>(a: Cell) { val r = same(a, 1); verify(same(a, 1) === r) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>conditional<!>(c: Boolean, a: @Unique Cell, b: @Unique Cell) { val r = same(if (c) a else b, 1); r.n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Cell) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ same(<!LOCALITY_MISMATCH!>a<!>, 1) }<!>
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>moved<!>(a: @Unique Cell, h: @Unique Holder) { val r = <!UNSUPPORTED_OWNERSHIP!>same(a, run { h.cell = a; 1 })<!>; r.n = 5; verify(h.cell.n == 4) }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Cell>) { val x = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { same(x, 1) } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(a: @Unique Cell) { val r = same(a, 1); r.n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
}

<!VIPER_TEXT!>object ChangesClause<!> {
    fun <!VIPER_TEXT!>set<!>(cell: Cell, value: Int) { postconditions<Unit> { changes(cell); cell.n == value }; cell.n = value }

    fun <!VIPER_TEXT!>verifies<!>(a: Cell, b: Cell) { preconditions { a !== b; b.n == 4 }; set(a, 1); verify(b.n == 4) }
    fun <!VIPER_TEXT!>conditional<!>(c: Boolean, a: Cell, b: Cell) { preconditions { a !== b; a.n == 4 }; set(if (c) a else b, 1); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.n == 4<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Cell) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ set(<!LOCALITY_MISMATCH!>a<!>, 1) }<!>
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>moved<!>(a: @Unique Cell, h: @Unique Holder) { preconditions { a.n == 4 }; <!UNSUPPORTED_OWNERSHIP!>set(a, run { h.cell = a; 1 })<!>; verify(h.cell.n == 4) }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Cell>) { val x = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { set(x, 1) } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(a: @Unique Cell) { preconditions { a.n == 4 }; set(a, 1); verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
}
