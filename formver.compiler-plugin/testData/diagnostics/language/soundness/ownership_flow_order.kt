// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var n: Int)

<!VIPER_TEXT!>class Holder<!>(var cell: @Unique Cell)

<!VIPER_TEXT!>class HolderBox<!>(var h: Holder)

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>afterLiteral<!>(h: @Unique Holder, g: @Unique Holder, s: HolderBox) { g.cell = h.cell; val o = object : Any() {}; s.h = <!ESCAPE_UNIQUENESS_INCONSISTENCY!>h<!>; g.cell.n = 1; <!INVALID_MOVED_ACCESS!>s.h.cell<!>.n = 2; verify(g.cell.n == 1) }

fun <!VIPER_TEXT!>afterLiteralVerifies<!>(h: @Unique Holder, g: @Unique Holder) { val o = object : Any() {}; g.cell.n = 1; h.cell.n = 2; verify(g.cell.n == 1) }

<!VIPER_TEXT!>class SecondaryBody<!>(val k: Int) { <!VERIFICATION_SKIPPED!>constructor(h: @Unique Holder, g: @Unique Holder, b: HolderBox) : this(run { g.cell = h.cell; 1 }) { b.h = <!ESCAPE_UNIQUENESS_INCONSISTENCY!>h<!>; g.cell.n = 1; <!INVALID_MOVED_ACCESS!>b.h.cell<!>.n = 2; verify(g.cell.n == 1) }<!> }

<!VIPER_TEXT!>class SecondaryBodyVerifies<!>(val k: Int) { constructor(h: @Unique Holder, g: @Unique Holder) : this(1) { g.cell.n = 1; h.cell.n = 2; verify(g.cell.n == 1) } }

<!VIPER_TEXT!>class GivenToThis<!>(val cell: @Unique Cell) { <!VERIFICATION_SKIPPED!>constructor(a: @Unique Cell, v: Int) : this(a) { <!INVALID_MOVED_ACCESS!>a<!>.n = 5; cell.n = 4; verify(a.n == 5) }<!> }

<!VIPER_TEXT!>class InitBlock<!><!VERIFICATION_SKIPPED!>(h: @Unique Holder, g: @Unique Holder, b: HolderBox)<!> { init { g.cell = h.cell; b.h = <!ESCAPE_UNIQUENESS_INCONSISTENCY!>h<!>; g.cell.n = 1; <!INVALID_MOVED_ACCESS!>b.h.cell<!>.n = 2; verify(g.cell.n == 1) } }

<!VIPER_TEXT!>class LaterInitBlock<!><!VERIFICATION_SKIPPED!>(h: @Unique Holder, g: @Unique Holder, b: HolderBox)<!> { init { g.cell = h.cell }; init { b.h = <!ESCAPE_UNIQUENESS_INCONSISTENCY!>h<!>; g.cell.n = 1; <!INVALID_MOVED_ACCESS!>b.h.cell<!>.n = 2; verify(g.cell.n == 1) } }

<!VERIFICATION_SKIPPED!>class InitBlockAfterProperty<!>(a: @Unique Cell, h: @Unique Holder) { val k: Int = run { h.cell = a; 1 }; init { <!INVALID_MOVED_ACCESS!>a<!>.n = 5; h.cell.n = 4; verify(a.n == 5) } }

<!VIPER_TEXT!>class InitBlocksVerify<!>(h: @Unique Holder, g: @Unique Holder) { init { g.cell.n = 1 }; init { h.cell.n = 2; verify(g.cell.n == 1) } }
