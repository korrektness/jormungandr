// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var n: Int)

<!VIPER_TEXT!>class Source<!>(val kept: Cell) {
    fun <!VIPER_TEXT!>fresh<!>(): @Unique Cell = Cell(0)
    fun <!VIPER_TEXT!>freshOrNull<!>(): @Unique Cell? = Cell(0)
    fun <!VIPER_TEXT!>shared<!>(): Cell = kept
}

<!VIPER_TEXT!>class Box<!><T>(val item: T) {
    fun <!VIPER_TEXT!>get<!>(): T = item
}

fun <T> <!VIPER_TEXT!>same<!>(x: T): T = x
fun <T> <!VIPER_TEXT!>first<!>(x: T, y: T): T = x
fun <R> <!VIPER_TEXT!>once<!>(f: () -> R): R = f()
fun <R> <!VIPER_TEXT!>pick<!>(f: () -> R, g: () -> R): R = f()
fun <T> <!VIPER_TEXT!>box<!>(x: T): @Unique Box<T> = Box(x)
fun <T> T.<!VIPER_TEXT!>self<!>(): T = this
inline fun <R> <!VIPER_TEXT!>inlined<!>(f: () -> R): R = f()

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>sameCall<!>(c: Source): @Unique Cell = <!UNIQUENESS_MISMATCH!>same(c.fresh())<!>
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>firstCall<!>(c: Source): @Unique Cell = <!UNIQUENESS_MISMATCH!>first(c.fresh(), c.shared())<!>
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>onceCall<!>(c: Source): @Unique Cell = <!UNIQUENESS_MISMATCH!>once(c::fresh)<!>
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>pickCall<!>(c: Source): @Unique Cell = <!UNIQUENESS_MISMATCH!>pick(c::fresh, c::shared)<!>
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>selfCall<!>(c: Source): @Unique Cell = <!UNIQUENESS_MISMATCH!>c.fresh().self()<!>
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>localCall<!>(c: Source): @Unique Cell {
    val x = same(c.fresh())
    return <!UNIQUENESS_MISMATCH!>x<!>
}
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>memberCall<!>(c: Source): @Unique Cell {
    val b = Box(c.fresh())
    return <!UNIQUENESS_MISMATCH!>b.get()<!>
}
fun <!VIPER_TEXT!>genericClass<!>(c: Source): @Unique Box<Cell> = box(c.shared())
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>inlinedCall<!>(c: Source): @Unique Cell = <!UNIQUENESS_MISMATCH!>inlined { c.fresh() }<!>
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>inlinedReference<!>(c: Source): @Unique Cell = <!UNIQUENESS_MISMATCH!>inlined(c::fresh)<!>
fun <!VIPER_TEXT!>runCall<!>(c: Source): @Unique Cell = run { c.fresh() }
fun <!VIPER_TEXT!>runReference<!>(c: Source): @Unique Cell = run(c::fresh)
fun <!VIPER_TEXT!>letCall<!>(c: Source): @Unique Cell = c.let { it.fresh() }
fun <!VIPER_TEXT!>letReference<!>(c: Source): @Unique Cell = c.let(Source::fresh)
fun <!VIPER_TEXT!>withCall<!>(c: Source): @Unique Cell = with(c) { fresh() }
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>alsoCall<!>(c: Source): @Unique Cell = <!UNIQUENESS_MISMATCH!>c.fresh().also { it.n = 1 }<!>
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>applyCall<!>(c: Source): @Unique Cell = <!UNIQUENESS_MISMATCH!>c.fresh().apply { n = 1 }<!>
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>takeIfCall<!>(c: Source): @Unique Cell? = <!UNIQUENESS_MISMATCH!>c.fresh().takeIf { it.n == 0 }<!>
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>notNull<!>(c: Source): @Unique Cell = <!UNIQUENESS_MISMATCH!>requireNotNull(c.freshOrNull())<!>
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>constructorReference<!>(): @Unique Cell {
    val f = ::Cell
    return <!UNIQUENESS_MISMATCH!>f(1)<!>
}
fun <!VIPER_TEXT!>contextCall<!>(c: Source): @Unique Cell = context(c) { c.fresh() }
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>runMixed<!>(c: Source, b: Boolean): @Unique Cell = run { <!UNIQUENESS_MISMATCH!>if (b) c.fresh() else c.shared()<!> }
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>runEarly<!>(c: Source, b: Boolean): @Unique Cell = run {
    if (b) return@run <!UNIQUENESS_MISMATCH!>c.shared()<!>
    c.fresh()
}
fun <!VIPER_TEXT!>runNested<!>(c: Source): @Unique Cell = run { c.let { it.fresh() } }
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>runGeneric<!>(c: Source): @Unique Cell = run { <!UNIQUENESS_MISMATCH!>same(c.fresh())<!> }
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>runValue<!>(c: Source): @Unique Cell {
    val f = { c.fresh() }
    return <!UNIQUENESS_MISMATCH!>run(f)<!>
}
fun <!VIPER_TEXT!>runLocalReference<!>(c: Source): @Unique Cell {
    val f = c::fresh
    return run(f)
}
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>inferredGeneric<!>(c: Source) = <!UNIQUENESS_MISMATCH!>same(c.fresh())<!>
fun <!VIPER_TEXT!>inferredCaller<!>(c: Source): @Unique Cell = inferredGeneric(c)
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>memberTwice<!>(c: Source) {
    val b = Box(c.fresh())
    val x: @Unique Cell = <!UNIQUENESS_MISMATCH!>b.get()<!>
    val y: @Unique Cell = <!UNIQUENESS_MISMATCH!>b.get()<!>
    verify(x !== y)
}
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>runLocal<!>(c: Source): Int {
    val x = run { <!UNIQUENESS_MISMATCH!>same(c.fresh())<!> }
    return x.n
}
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>lambdaStored<!>(c: Source): Cell {
    val f = <!UNSUPPORTED_OWNERSHIP, VERIFICATION_SKIPPED!>{ <!UNIQUENESS_MISMATCH!>same(c.fresh())<!> }<!>
    return f()
}
<!VIPER_TEXT!>class VarBox<!><T>(var item: T)
<!VIPER_TEXT!>class OwnerBox<!><T>(val tag: T, var owned: @Unique Cell)

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>memberProperty<!>(c: Source): @Unique Cell {
    val b = Box(c.fresh())
    return <!UNIQUENESS_MISMATCH!>b.item<!>
}
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>memberVar<!>(c: Source): @Unique Cell {
    val b = VarBox(c.fresh())
    return <!UNIQUENESS_MISMATCH!>b.item<!>
}
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>pairFirst<!>(c: Source): @Unique Cell = <!OPAQUE_CALL, UNIQUENESS_MISMATCH!>Pair(c.fresh(), 1).first<!>
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>propertyLocal<!>(c: Source): @Unique Cell {
    val x = Box(c.fresh()).item
    return <!UNIQUENESS_MISMATCH!>x<!>
}
fun <!VIPER_TEXT!>sharedPropertyRead<!>(c: Source): Int = Box(c.fresh()).item.n
fun <!VIPER_TEXT!>declaredUniqueProperty<!>(b: @Unique OwnerBox<Int>): @Unique Cell = b.owned
fun <!VIPER_TEXT!>withReordered<!>(c: Source): @Unique Cell = with(block = { fresh() }, receiver = c)
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>withReorderedShared<!>(c: Source): @Unique Cell = <!UNIQUENESS_MISMATCH!>with(block = { c.kept }, receiver = c::fresh)<!>
fun <!VIPER_TEXT!>contextReordered<!>(c: Source): @Unique Cell = context(block = { c.fresh() }, with = c)

open <!VIPER_TEXT!>class OpenBox<!><T>(val tag: T, var owned: @Unique Cell)
<!VIPER_TEXT!>class IntOpenBox<!>(c: @Unique Cell) : OpenBox<Int>(0, c)
open <!VIPER_TEXT!>class Counter<!><T>(var n: Int)
<!VIPER_TEXT!>class ResetCounter<!> : Counter<Int>(1) {
    init { n = 5 }
}

fun <!VIPER_TEXT!>take<!>(c: @Unique Cell) {}
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>sharedReceiver<!>(b: OwnerBox<Int>): @Unique Cell = <!UNIQUENESS_MISMATCH!>b.owned<!>
fun <!VIPER_TEXT!>twoReceivers<!>(a: @Unique OwnerBox<Int>, b: @Unique OwnerBox<Int>) {
    take(a.owned)
    take(b.owned)
    a.owned = Cell(1)
    b.owned = Cell(2)
}
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>movedThroughSupertype<!>(a: @Unique IntOpenBox) {
    take(a.owned)
    take(<!INVALID_MOVED_ACCESS!>(a as OpenBox<*>).owned<!>)
    a.owned = Cell(1)
}
