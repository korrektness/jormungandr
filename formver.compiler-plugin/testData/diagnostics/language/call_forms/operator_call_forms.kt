// DIAGNOSTIC_KINDS
// FULL_JDK
import java.util.concurrent.atomic.AtomicReference
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var n: Int)

<!VIPER_TEXT!>class Keeper<!> {
    var n = 4
    override fun <!VIPER_TEXT!>toString<!>(): String { n = 5; return "" }
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean { n = 5; return true }
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = 0
}

<!VIPER_TEXT!>class KeeperHolder<!>(var keeper: @Unique Keeper)

<!VIPER_TEXT!>object Equality<!> {
    fun <!VIPER_TEXT!>verifies<!>(a: @Unique Cell, b: Cell) { preconditions { a.n == 4 }; val r = a == b; verify(a.n == 4) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>conditional<!>(c: Boolean, a: @Unique Keeper, b: @Unique Keeper, o: Any) { val r = (if (c) a else b) == o; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Keeper, o: Any) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ val r = <!LOCALITY_MISMATCH!>a<!> == o }<!>
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>moved<!>(a: @Unique Keeper, h: @Unique KeeperHolder, o: Any) { val r = <!UNSUPPORTED_OWNERSHIP!>a == run { h.keeper = a; o }<!>; verify(h.keeper.n == 4) }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Cell>, y: Cell?) { val x = <!OPAQUE_CALL!>ref.get()<!>; val r = x == y; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!r || x != null<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(a: @Unique Keeper, o: Any) { val r = a == o; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
}

<!VIPER_TEXT!>object WhenBranch<!> {
    fun <!VIPER_TEXT!>verifies<!>(a: @Unique Cell, b: Cell) { preconditions { a.n == 4 }; when (a) { b -> { }; else -> { } }; verify(a.n == 4) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>conditional<!>(c: Boolean, a: @Unique Keeper, b: @Unique Keeper, o: Any) { when (if (c) a else b) { o -> { }; else -> { } }; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Keeper, o: Any) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ when (o) { <!LOCALITY_MISMATCH!>a<!> -> { }; else -> { } } }<!>
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>moved<!>(a: @Unique Keeper, h: @Unique KeeperHolder, o: Any) { when (a) { <!UNSUPPORTED_OWNERSHIP!>run { h.keeper = a; o }<!> -> { }; else -> { } }; verify(h.keeper.n == 4) }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Cell>, y: Cell?) { val x = <!OPAQUE_CALL!>ref.get()<!>; var hit = false; when (x) { y -> hit = true; else -> { } }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!hit || x != null<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(a: @Unique Keeper, o: Any) { when (o) { a -> { }; else -> { } }; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
}

<!VIPER_TEXT!>object Template<!> {
    fun <!VIPER_TEXT!>verifies<!>(a: @Unique Keeper, b: @Unique Keeper) { preconditions { b.n == 4 }; val s = "$a"; verify(b.n == 4) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>conditional<!>(c: Boolean, a: @Unique Keeper, b: @Unique Keeper) { val s = "${if (c) a else b}"; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Keeper) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ val s = "$<!LOCALITY_MISMATCH!>a<!>" }<!>
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>moved<!>(a: @Unique Keeper, h: @Unique KeeperHolder) { val s = "$a${run { h.keeper = <!INVALID_MOVED_ACCESS!>a<!>; "" }}"; verify(h.keeper.n == 4) }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Cell>) { val x = <!OPAQUE_CALL!>ref.get()<!>; val s = "$x"; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x != null<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(a: @Unique Keeper) { val s = "$a"; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
}

<!VIPER_TEXT!>class Ranked<!>(var n: Int) : Comparable<Ranked> {
    override fun <!VIPER_TEXT!>compareTo<!>(other: Ranked): Int { n = 5; other.n = 5; return 0 }
}

<!VIPER_TEXT!>class RankedHolder<!>(var ranked: @Unique Ranked)

<!VIPER_TEXT!>object Comparison<!> {
    fun <!VIPER_TEXT!>verifies<!>(a: Ranked, o: Ranked, b: @Unique Ranked) { preconditions { b.n == 4 }; val r = a < o; verify(b.n == 4) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>conditional<!>(c: Boolean, a: @Unique Ranked, b: @Unique Ranked, o: Ranked) { val r = (if (c) a else b) < o; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Ranked, o: Ranked) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ val r = o < <!LOCALITY_MISMATCH!>a<!> }<!>
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>moved<!>(a: @Unique Ranked, h: @Unique RankedHolder, o: Ranked) { val r = <!UNSUPPORTED_OWNERSHIP!>a < run { h.ranked = a; o }<!>; verify(h.ranked.n == 4) }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Ranked>, o: Ranked) { val x = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { o < x } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(a: @Unique Ranked, o: Ranked) { val r = a < o; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
}

<!VIPER_TEXT!>object RangeLoop<!> {
    fun <!VIPER_TEXT!>verifies<!>(n: Int) { for (i in 0 until n) { verify(i < n) } }
    fun <!VIPER_TEXT!>conditional<!>(c: Boolean, a: Int, b: Int) { for (i in 0 until (if (c) a else b)) { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>i < a<!>) } }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Int>) { val x = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { for (i in <!OPAQUE_CALL, OPAQUE_CALL, OPAQUE_CALL, UNCHECKED_LIBRARY_CALL!>0 until x<!>) { } } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
}
