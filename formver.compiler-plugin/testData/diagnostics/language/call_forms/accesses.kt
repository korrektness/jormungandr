// DIAGNOSTIC_KINDS
// FULL_JDK
import java.awt.GridBagConstraints
import java.awt.Insets
import java.util.concurrent.atomic.AtomicReference
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var n: Int)

<!VIPER_TEXT!>class Holder<!>(var cell: @Unique Cell)

<!VIPER_TEXT!>class Link<!>(var cell: Cell, val value: Int)

<!VIPER_TEXT!>object PropertyRead<!> {
    val Cell.self: Cell <!VIPER_TEXT!>get<!>() = this

    fun <!VIPER_TEXT!>verifies<!>(a: @Unique Cell) { preconditions { a.n == 4 }; val r = a.n; verify(r == 4) }
    fun <!VIPER_TEXT!>conditional<!>(c: Boolean, a: @Unique Cell, b: @Unique Cell) { val r = (if (c) a else b).n; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == a.n<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Cell) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ <!LOCALITY_MISMATCH!>a<!>.self }<!>
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Cell>) { val x = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { x.n } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(a: @Unique Cell) { val r = a.self; r.n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
}

<!VIPER_TEXT!>object PropertyWrite<!> {
    fun <!VIPER_TEXT!>verifies<!>(a: @Unique Cell, b: @Unique Cell) { preconditions { b.n == 4 }; a.n = 1; verify(b.n == 4) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>conditional<!>(c: Boolean, a: @Unique Cell, b: @Unique Cell) { preconditions { a.n == 4 }; <!UNSUPPORTED_OWNERSHIP!>(if (c) a else b).n = 1<!>; verify(a.n == 4) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Cell, link: Link) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ link.cell = <!LOCALITY_MISMATCH!>a<!> }<!>
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>moved<!>(a: @Unique Cell, h: @Unique Holder) { preconditions { a.n == 4 }; <!UNSUPPORTED_OWNERSHIP!>a.n = run { h.cell = a; 1 }<!>; verify(h.cell.n == 4) }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Cell>) { val x = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { x.n = 1 } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(a: @Unique Cell, link: Link) { link.cell = a; link.cell.n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
}

<!VIPER_TEXT!>class Store<!>(var stored: Cell) {
    operator fun <!VIPER_TEXT!>getValue<!>(thisRef: Any?, property: Any?): Cell = stored
    operator fun <!VIPER_TEXT!>setValue<!>(thisRef: Any?, property: Any?, value: Cell) { stored = value }
}

<!VERIFICATION_SKIPPED!>class Delegating<!>(store: Store) {
    var <!VIPER_TEXT, VIPER_TEXT!>cell<!>: Cell by store
}

<!VIPER_TEXT!>class DelegatingHolder<!>(var held: @Unique Delegating)

<!VIPER_TEXT!>object DelegatedProperty<!> {
    fun <!VIPER_TEXT!>verifies<!>(d: Delegating, a: @Unique Cell, b: @Unique Cell) { preconditions { b.n == 4 }; d.cell = a; verify(b.n == 4) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>conditional<!>(d: Delegating, c: Boolean, a: @Unique Cell, b: @Unique Cell) { d.cell = if (c) a else b; d.cell.n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(d: Delegating, a: @Borrowed Cell) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ d.cell = <!LOCALITY_MISMATCH!>a<!> }<!>
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>moved<!>(d: @Unique Delegating, h: @Unique DelegatingHolder, a: Cell) { <!UNSUPPORTED_OWNERSHIP!>d.cell = run { h.held = d; a }<!> }
    fun <!VIPER_TEXT!>nullPlatform<!>(d: Delegating, ref: AtomicReference<Cell>) { val x = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { d.cell = x } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(d: Delegating, a: @Unique Cell) { d.cell = a; d.cell.n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
}

<!VIPER_TEXT!>class InsetsHolder<!>(var insets: @Unique Insets)

<!VIPER_TEXT!>object JavaField<!> {
    fun <!VIPER_TEXT!>verifies<!>(g: GridBagConstraints, a: Insets, b: @Unique Cell) { preconditions { b.n == 4 }; g.insets = a; verify(b.n == 4) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>conditional<!>(g: GridBagConstraints, c: Boolean, a: @Unique Insets, b: @Unique Insets) { g.insets = if (c) a else b; <!OPAQUE_CALL!>g.insets<!>.top = 5; val r = <!OPAQUE_CALL!><!INVALID_MOVED_ACCESS!>a<!>.top<!>; verify(r == 4) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(g: GridBagConstraints, a: @Borrowed Insets) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ g.insets = <!LOCALITY_MISMATCH!>a<!> }<!>
    fun <!VIPER_TEXT!>moved<!>(a: @Unique Insets, h: @Unique InsetsHolder) { a.top = 4; a.top = run { h.insets = a; 1 }; val r = <!OPAQUE_CALL!>h.insets.top<!>; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == 4<!>) }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Insets>) { val x = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { x.top = 1 } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(g: GridBagConstraints, a: @Unique Insets) { g.insets = a; <!OPAQUE_CALL!>g.insets<!>.top = 5; val r = <!OPAQUE_CALL!><!INVALID_MOVED_ACCESS!>a<!>.top<!>; verify(r == 4) }
}

<!VIPER_TEXT!>class Guarded<!>(var cell: Cell?) {
    init { require(cell != null) }
    @Law @Pure fun filled() = cell != null
}

<!VIPER_TEXT!>class GuardedHolder<!>(var guarded: @Unique Guarded)

<!VIPER_TEXT!>object LawBoundWrite<!> {
    fun <!VIPER_TEXT!>verifies<!>(g: Guarded, a: Cell) { g.cell = a }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>conditional<!>(c: Boolean, g: Guarded, a: Cell) { g.cell = if (c) a else null }<!>
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(g: Guarded, a: @Borrowed Cell) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ g.cell = <!LOCALITY_MISMATCH!>a<!> }<!>
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>moved<!>(g: @Unique Guarded, h: @Unique GuardedHolder, a: Cell, b: Cell) { preconditions { g.cell === a; a !== b }; <!UNSUPPORTED_OWNERSHIP!>g.cell = run { h.guarded = g; b }<!>; verify(h.guarded.cell === a) }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>nullPlatform<!>(g: Guarded, ref: AtomicReference<Cell>) { g.cell = <!OPAQUE_CALL!>ref.get()<!> }<!>
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(g: Guarded, a: @Unique Cell) { g.cell = a; g.cell!!.n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
}

<!VIPER_TEXT!>class Items<!>(val cells: @Unique Array<Cell?>) {
    init { require(cells.size == 1 && cells[0] != null) }
    @Law @Pure fun filled() = cells.size == 1 && cells[0] != null
}

<!VIPER_TEXT!>object HeldArray<!> {
    fun <!VIPER_TEXT!>verifies<!>(g: Items, a: Cell) { g.cells[0] = a }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>conditional<!>(c: Boolean, g: Items, a: Cell) { g.cells[0] = if (c) a else null }<!>
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(g: Items, a: @Borrowed Cell) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ g.cells[0] = <!LOCALITY_MISMATCH!>a<!> }<!>
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>moved<!>(g: Items, a: @Unique Cell, h: @Unique Holder) { preconditions { a.n == 4 }; <!UNSUPPORTED_OWNERSHIP!>g.cells.set(value = a, index = run { h.cell = a; 0 })<!>; g.cells[0]!!.n = 5; verify(h.cell.n == 4) }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>nullPlatform<!>(g: Items, ref: AtomicReference<Cell>) { g.cells[0] = <!OPAQUE_CALL!>ref.get()<!> }<!>
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(g: Items, a: @Unique Cell) { g.cells[0] = a; g.cells[0]!!.n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
}

@OwnerToken <!VIPER_TEXT!>class Token<!>

<!VIPER_TEXT!>class Marked<!>(var n: Int, @OwnerMark val ownedBy: Token?)

<!VIPER_TEXT!>class Builder<!>(var root: Marked) {
    var token: @Unique Token = Token()
}

<!VIPER_TEXT!>class TokenHolder<!>(var token: @Unique Token)

<!VIPER_TEXT!>object OwnerMarkWrite<!> {
    fun <!VIPER_TEXT!>verifies<!>(m: Marked, t: Token) { preconditions { live(t) }; if (m.ownedBy === t) m.n = 1 }
    fun <!VIPER_TEXT!>conditional<!>(c: Boolean, m: Marked, k: Marked, t: Token) { preconditions { live(t) }; if (m.ownedBy === t) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>(if (c) m else k).n = 1<!> }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(b: Builder, t: @Borrowed Token) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ b.token = <!LOCALITY_MISMATCH, UNIQUENESS_MISMATCH!>t<!> }<!>
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>moved<!>(b: Builder, t: @Unique Token, h: <!INVALID_OWNER_MARK!>@Unique TokenHolder<!>) { b.token = run { h.token = t; <!INVALID_MOVED_ACCESS!>t<!> } }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>nullPlatform<!>(b: Builder, ref: AtomicReference<Token>) { b.token = <!OPAQUE_CALL, UNIQUENESS_MISMATCH!>ref.get()<!> }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(b: Builder, t: @Unique Token) { b.token = t; Marked(1, <!INVALID_MOVED_ACCESS!>t<!>) }
}
