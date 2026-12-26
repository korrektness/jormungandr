// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
// FULL_JDK
import java.util.concurrent.atomic.AtomicReference
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var n: Int)

<!VIPER_TEXT!>class Holder<!>(var cell: @Unique Cell)

<!VIPER_TEXT!>object ArrayStore<!> {
    fun <!VIPER_TEXT!>verifies<!>(xs: Array<Cell>, a: Cell) { preconditions { xs.size > 0 }; xs[0] = a; verify(xs[0] === a) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>conditional<!>(xs: Array<Cell>, c: Boolean, a: @Unique Cell, b: @Unique Cell) { preconditions { xs.size > 0 }; xs[0] = if (c) a else b; xs[0].n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(xs: Array<Cell>, a: @Borrowed Cell) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ preconditions { xs.size > 0 }; xs[0] = <!LOCALITY_MISMATCH!>a<!> }<!>
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>moved<!>(xs: Array<Cell>, a: @Unique Cell, h: @Unique Holder) { preconditions { xs.size > 0; a.n == 4 }; <!UNSUPPORTED_OWNERSHIP!>xs.set(value = a, index = run { h.cell = a; 0 })<!>; xs[0].n = 5; verify(h.cell.n == 4) }
    fun <!VIPER_TEXT!>nullPlatform<!>(xs: Array<Cell>, ref: AtomicReference<Cell>) { preconditions { xs.size > 0 }; val x = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { xs[0] = x } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(xs: Array<Cell>, a: @Unique Cell) { preconditions { xs.size > 0 }; xs[0] = a; xs[0].n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
}

<!VIPER_TEXT!>object ListFactory<!> {
    fun <!VIPER_TEXT!>verifies<!>(a: Cell, b: Cell) { val xs = listOf(a, b); verify(xs.size == 2) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>conditional<!>(c: Boolean, a: @Unique Cell, b: @Unique Cell) { val xs = listOf(if (c) a else b); <!UNCHECKED_LIBRARY_CALL!>xs[0]<!>.n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Cell) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ listOf(<!LOCALITY_MISMATCH!>a<!>) }<!>
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>moved<!>(a: @Unique Cell, h: @Unique Holder) { val xs = <!UNSUPPORTED_OWNERSHIP!>listOf(a, run { h.cell = a; Cell(0) })<!>; xs[0].n = 5; verify(h.cell.n == 4) }
    fun <!VERIFICATION_SKIPPED!>nullPlatform<!>(ref: AtomicReference<Cell>) { val x = <!OPAQUE_CALL!>ref.get()<!>; listOf<Cell>(<!UNSUPPORTED_FEATURE!>x<!>); verify(x != null) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(a: @Unique Cell) { val xs = listOf(a); <!UNCHECKED_LIBRARY_CALL!>xs[0]<!>.n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
}

<!VIPER_TEXT!>object UnownedMember<!> {
    fun <!VIPER_TEXT!>verifies<!>(xs: MutableList<Cell>, a: @Unique Cell, b: @Unique Cell) { preconditions { b.n == 4 }; <!UNCHECKED_LIBRARY_CALL!>xs.add(a)<!>; verify(b.n == 4) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>conditional<!>(xs: MutableList<Cell>, c: Boolean, a: @Unique Cell, b: @Unique Cell) { <!UNCHECKED_LIBRARY_CALL!>xs.add(if (c) a else b)<!>; <!UNCHECKED_LIBRARY_CALL!>xs[0]<!>.n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(xs: MutableList<Cell>, a: @Borrowed Cell) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ <!UNCHECKED_LIBRARY_CALL!>xs.add(<!LOCALITY_MISMATCH!>a<!>)<!> }<!>
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>moved<!>(xs: MutableList<Cell>, a: @Unique Cell, h: @Unique Holder) { <!UNCHECKED_LIBRARY_CALL, UNSUPPORTED_OWNERSHIP!>xs.add(element = a, index = run { h.cell = a; 0 })<!>; <!UNCHECKED_LIBRARY_CALL!>xs[0]<!>.n = 5; verify(h.cell.n == 4) }
    fun <!VIPER_TEXT!>nullPlatform<!>(xs: MutableList<Cell>, ref: AtomicReference<Cell>) { val x = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { <!UNCHECKED_LIBRARY_CALL!>xs.add(x)<!> } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(xs: MutableList<Cell>, a: @Unique Cell) { <!UNCHECKED_LIBRARY_CALL!>xs.add(a)<!>; <!UNCHECKED_LIBRARY_CALL!>xs[0]<!>.n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
}
